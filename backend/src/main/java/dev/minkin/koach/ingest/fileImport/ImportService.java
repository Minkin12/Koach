package dev.minkin.koach.ingest.fileImport;

import dev.minkin.koach.configuration.KoachProperties;
import dev.minkin.koach.jobs.JobLock;
import dev.minkin.koach.util.Hashing;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Imports export files dropped in the imports folder (/imports in the container).
 *
 * Owns the bookkeeping: listing files, recognising them, hashing (same content twice is a no-op),
 * import_file status, one import at a time, and cleanup. The reading itself is done by the
 * {@link FileImporter} for the file's type.
 */
@Service
@Slf4j
public class ImportService {

    static final String LOCK = "import";

    private final ImportFileRepository files;
    private final Map<ImportType, FileImporter> importers = new EnumMap<>(ImportType.class);
    private final JobLock jobLock;
    private final TaskExecutor executor;
    private final ObjectMapper objectMapper;
    private final Path importsDir;

    ImportService(ImportFileRepository files,
                  List<FileImporter> importers,
                  JobLock jobLock,
                  @Qualifier("applicationTaskExecutor") TaskExecutor executor,
                  ObjectMapper objectMapper,
                  KoachProperties props) {
        this.files = files;
        for (FileImporter importer : importers) {
            if (this.importers.put(importer.type(), importer) != null) {
                throw new IllegalStateException("Two importers for " + importer.type());
            }
        }
        this.jobLock = jobLock;
        this.executor = executor;
        this.objectMapper = objectMapper;
        this.importsDir = Path.of(props.imports().dir()).toAbsolutePath().normalize();
    }

    /** Files in the imports folder, with their detected type and last import (if any). */
    public List<ImportListing> list() throws IOException {
        if (!Files.isDirectory(importsDir)) {
            return List.of();
        }
        try (Stream<Path> paths = Files.list(importsDir)) {
            return paths
                    .filter(Files::isRegularFile)
                    .filter(p -> !p.getFileName().toString().startsWith("."))
                    .sorted()
                    .map(this::listing)
                    .toList();
        }
    }

    public Optional<ImportFile> get(long id) {
        return files.findById(id);
    }

    /**
     * Registers the file and imports it in the background.
     * Same content already imported successfully → returns that row and does nothing.
     *
     * @throws IllegalArgumentException    name is not a plain file name
     * @throws NoSuchFileException         no such file in the imports folder
     * @throws UnsupportedImportException  not a recognised export, or no importer for its type yet
     * @throws ImportInProgressException   another import is pending or running
     */
    public ImportFile start(String filename) throws IOException {
        Path file = resolve(filename);
        ImportType type = ImportFormats.detect(file)
                .orElseThrow(() -> new UnsupportedImportException(filename + " is not a recognised export"));
        if (!importers.containsKey(type)) {
            throw new UnsupportedImportException("No importer for " + type.getValue() + " yet");
        }
        if (files.anyUnfinished()) {
            throw new ImportInProgressException();
        }

        String sha256 = Hashing.sha256Hex(file);
        Optional<ImportFile> existing = files.findBySha256(sha256);
        if (existing.isPresent() && existing.get().status() == ImportStatus.DONE) {
            log.info("{} was already imported as import {}; nothing to do", filename, existing.get().id());
            return existing.get();
        }

        long id = existing.isPresent()
                ? files.restart(existing.get().id(), filename)
                : files.insert(filename, Files.size(file), sha256, type);

        executor.execute(() -> run(id, type, file));
        return files.findById(id).orElseThrow();
    }

    private void run(long id, ImportType type, Path file) {
        boolean ran = jobLock.runExclusive(LOCK, () -> {
            files.markRunning(id);
            log.info("Import {} started: {} ({})", id, file.getFileName(), type.getValue());
            try {
                ImportResult result = importers.get(type).importFile(id, file);
                files.markDone(id, result.rowsImported(), objectMapper.writeValueAsString(result.details()));
                log.info("Import {} done: {} rows", id, result.rowsImported());
            } catch (Exception e) {
                log.error("Import {} failed", id, e);
                files.markFailed(id, abbreviate(e.toString()));
            } finally {
                files.deleteStaging(id);
            }
        });
        if (!ran) {
            files.markFailed(id, "another import was running");
        }
    }

    /** A restart mid-import leaves rows pending/running forever, which would block every new import. */
    @EventListener(ApplicationReadyEvent.class)
    void failInterruptedImports() {
        int interrupted = files.failUnfinished("interrupted by a restart");
        if (interrupted > 0) {
            log.warn("Marked {} interrupted import(s) as failed; start them again to retry", interrupted);
        }
    }

    // ---------- helpers ----------

    private ImportListing listing(Path file) {
        String name = file.getFileName().toString();
        return new ImportListing(name, size(file), ImportFormats.detect(file).orElse(null),
                files.findLatestByFilename(name).orElse(null));
    }

    /** Plain file names only: no directories, nothing outside the imports folder, no dotfiles. */
    private Path resolve(String filename) throws NoSuchFileException {
        if (filename == null || filename.isBlank() || filename.startsWith(".")
                || filename.contains("/") || filename.contains("\\")) {
            throw new IllegalArgumentException("Invalid file name: " + filename);
        }
        Path file = importsDir.resolve(filename).normalize();
        if (!file.startsWith(importsDir) || !Files.isRegularFile(file)) {
            throw new NoSuchFileException(filename);
        }
        return file;
    }

    private static long size(Path file) {
        try {
            return Files.size(file);
        } catch (IOException e) {
            return -1;
        }
    }

    private static String abbreviate(String message) {
        return message.length() <= 1000 ? message : message.substring(0, 997) + "...";
    }
}
