package dev.minkin.koach.ingest.fileImport;

import dev.minkin.koach.PostgresIntegrationTest;
import dev.minkin.koach.configuration.KoachProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The import bookkeeping against a real Postgres, with a fake importer and a synchronous executor
 * (the background run finishes before start() returns, so every assertion is deterministic).
 */
class ImportServiceTests extends PostgresIntegrationTest {

    @TempDir
    Path importsDir;

    @Autowired
    private ImportFileRepository repository;

    @Autowired
    private ObjectMapper objectMapper;

    private FakeImporter importer;
    private ImportService service;

    @BeforeEach
    void setUp() {
        truncateAll();
        importer = new FakeImporter();
        service = newService(importer);
    }

    // ---------- listing and detection ----------

    @Test
    void listsFilesWithTheirDetectedType() throws IOException {
        appleHealthZip("export.zip", "<HealthData/>");
        Files.writeString(importsDir.resolve("notes.txt"), "hello");
        Files.writeString(importsDir.resolve(".DS_Store"), "x");

        List<ImportListing> listing = service.list();

        assertThat(listing).extracting(ImportListing::filename).containsExactly("export.zip", "notes.txt");
        assertThat(listing).extracting(ImportListing::detectedType).containsExactly(ImportType.APPLE_HEALTH, null);
        assertThat(listing).extracting(ImportListing::lastImport).containsOnlyNulls();
    }

    @Test
    void aZipWithoutExportXmlIsNotAppleHealth() throws IOException {
        zip("photos.zip", "pics/one.jpg", "not xml");
        zip("renamed.zip", "Gesundheit_Export/export.xml", "<HealthData/>");

        assertThat(service.list()).extracting(ImportListing::detectedType)
                .containsExactly(null, ImportType.APPLE_HEALTH);
    }

    @Test
    void aMissingImportsFolderListsNothing() throws IOException {
        ImportService elsewhere = newService(importer, importsDir.resolve("does-not-exist"));

        assertThat(elsewhere.list()).isEmpty();
    }

    @Test
    void listingShowsTheLastImport() throws IOException {
        appleHealthZip("export.zip", "<HealthData/>");
        service.start("export.zip");

        ImportListing listed = service.list().getFirst();

        assertThat(listed.lastImport()).isNotNull();
        assertThat(listed.lastImport().status()).isEqualTo(ImportStatus.DONE);
    }

    // ---------- running ----------

    @Test
    void startRunsTheImporterAndRecordsTheResult() throws IOException {
        Path file = appleHealthZip("export.zip", "<HealthData/>");
        importer.result = new ImportResult(42, Map.of("cutoffs", Map.of("hr_bpm", "2026-12-07T05:00:00Z")));

        ImportFile started = service.start("export.zip");

        ImportFile done = service.get(started.id()).orElseThrow();
        assertThat(done.status()).isEqualTo(ImportStatus.DONE);
        assertThat(done.type()).isEqualTo(ImportType.APPLE_HEALTH);
        assertThat(done.filename()).isEqualTo("export.zip");
        assertThat(done.sizeBytes()).isEqualTo(Files.size(file));
        assertThat(done.sha256()).hasSize(64);
        assertThat(done.rowsImported()).isEqualTo(42);
        assertThat(done.startedAt()).isNotNull();
        assertThat(done.finishedAt()).isNotNull();
        assertThat(done.error()).isNull();
        assertThat(done.details().path("cutoffs").path("hr_bpm").asString()).isEqualTo("2026-12-07T05:00:00Z");
        assertThat(importer.calls).containsExactly(file);
    }

    @Test
    void theSameContentIsOnlyImportedOnce() throws IOException {
        appleHealthZip("export.zip", "<HealthData/>");
        long first = service.start("export.zip").id();

        Files.copy(importsDir.resolve("export.zip"), importsDir.resolve("export-copy.zip"));
        long second = service.start("export-copy.zip").id();

        assertThat(second).isEqualTo(first);
        assertThat(importer.calls).hasSize(1);
        assertThat(count("SELECT count(*) FROM import_file")).isEqualTo(1);
    }

    @Test
    void differentContentWithTheSameNameIsImportedAgain() throws IOException {
        appleHealthZip("export.zip", "<HealthData/>");
        long first = service.start("export.zip").id();

        appleHealthZip("export.zip", "<HealthData><Record/></HealthData>");   // a newer export
        long second = service.start("export.zip").id();

        assertThat(second).isNotEqualTo(first);
        assertThat(importer.calls).hasSize(2);
    }

    @Test
    void aFailedImportIsRecordedAndCanBeRetriedInTheSameRow() throws IOException {
        appleHealthZip("export.zip", "<HealthData/>");
        importer.failWith = new IllegalStateException("Unexpected unit 'stone' for weight_lb");

        long id = service.start("export.zip").id();

        ImportFile failed = service.get(id).orElseThrow();
        assertThat(failed.status()).isEqualTo(ImportStatus.FAILED);
        assertThat(failed.error()).contains("stone");

        importer.failWith = null;
        assertThat(service.start("export.zip").id()).isEqualTo(id);

        ImportFile retried = service.get(id).orElseThrow();
        assertThat(retried.status()).isEqualTo(ImportStatus.DONE);
        assertThat(retried.error()).isNull();
        assertThat(count("SELECT count(*) FROM import_file")).isEqualTo(1);
    }

    @Test
    void stagingRowsAreDeletedAfterwards() throws IOException {
        appleHealthZip("export.zip", "<HealthData/>");
        importer.stageRows = 3;

        service.start("export.zip");

        assertThat(importer.stagedDuringRun).isEqualTo(3);
        assertThat(count("SELECT count(*) FROM import_staging")).isZero();
    }

    @Test
    void stagingRowsAreDeletedWhenTheImportFails() throws IOException {
        appleHealthZip("export.zip", "<HealthData/>");
        importer.stageRows = 3;
        importer.failWith = new IllegalStateException("boom");

        service.start("export.zip");

        assertThat(count("SELECT count(*) FROM import_staging")).isZero();
    }

    // ---------- refusals ----------

    @ParameterizedTest
    @ValueSource(strings = {"../export.zip", "sub/export.zip", "..\\export.zip", ".env", "", " "})
    void onlyPlainFileNamesAreAccepted(String filename) {
        assertThatThrownBy(() -> service.start(filename)).isInstanceOf(IllegalArgumentException.class);
        assertThat(importer.calls).isEmpty();
    }

    @Test
    void aMissingFileIsReported() {
        assertThatThrownBy(() -> service.start("nope.zip")).isInstanceOf(NoSuchFileException.class);
    }

    @Test
    void anUnrecognisedFileIsRejected() throws IOException {
        Files.writeString(importsDir.resolve("notes.txt"), "hello");

        assertThatThrownBy(() -> service.start("notes.txt")).isInstanceOf(UnsupportedImportException.class);
        assertThat(count("SELECT count(*) FROM import_file")).isZero();
    }

    @Test
    void aTypeWithoutAnImporterIsRejected() throws IOException {
        appleHealthZip("export.zip", "<HealthData/>");
        ImportService noImporters = newService(null);

        assertThatThrownBy(() -> noImporters.start("export.zip"))
                .isInstanceOf(UnsupportedImportException.class)
                .hasMessageContaining("apple_health");
    }

    @Test
    void onlyOneImportAtATime() throws IOException {
        appleHealthZip("export.zip", "<HealthData/>");
        jdbc.sql("""
                INSERT INTO import_file (filename, size_bytes, sha256, type, status)
                VALUES ('other.zip', 1, 'abc', 'apple_health', 'running')
                """).update();

        assertThatThrownBy(() -> service.start("export.zip")).isInstanceOf(ImportInProgressException.class);
        assertThat(importer.calls).isEmpty();
    }

    @Test
    void twoImportersForOneTypeFailAtStartup() {
        assertThatThrownBy(() -> new ImportService(repository, List.of(new FakeImporter(), new FakeImporter()),
                jobLock, Runnable::run, objectMapper, props(importsDir)))
                .isInstanceOf(IllegalStateException.class);
    }

    // ---------- restarts ----------

    @Test
    void importsInterruptedByARestartAreMarkedFailed() {
        jdbc.sql("""
                INSERT INTO import_file (filename, size_bytes, sha256, type, status)
                VALUES ('a.zip', 1, 'aaa', 'apple_health', 'running'),
                       ('b.zip', 1, 'bbb', 'apple_health', 'pending'),
                       ('c.zip', 1, 'ccc', 'apple_health', 'done')
                """).update();

        service.failInterruptedImports();

        assertThat(jdbc.sql("SELECT filename || ':' || status FROM import_file ORDER BY filename")
                .query(String.class).list())
                .containsExactly("a.zip:failed", "b.zip:failed", "c.zip:done");
    }

    // ---------- helpers ----------

    private ImportService newService(FileImporter importer) {
        return newService(importer, importsDir);
    }

    private ImportService newService(FileImporter importer, Path dir) {
        List<FileImporter> importers = importer == null ? List.of() : List.of(importer);
        return new ImportService(repository, importers, jobLock, Runnable::run, objectMapper, props(dir));
    }

    private static KoachProperties props(Path dir) {
        return new KoachProperties("test-token", "America/New_York",
                new KoachProperties.Liftosaur(null, "https://liftosaur.test/api/v1", "/history", 30),
                new KoachProperties.Imports(dir.toString(), new KoachProperties.AppleHealth(List.of())));
    }

    private Path appleHealthZip(String name, String xml) throws IOException {
        return zip(name, "apple_health_export/export.xml", xml);
    }

    private Path zip(String name, String entry, String content) throws IOException {
        Path file = importsDir.resolve(name);
        try (OutputStream out = Files.newOutputStream(file); ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry(entry));
            zip.write(content.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return file;
    }

    /** Records calls; can stage rows, fail, or return a chosen result. */
    private final class FakeImporter implements FileImporter {

        final List<Path> calls = new ArrayList<>();
        ImportResult result = new ImportResult(0, Map.of());
        RuntimeException failWith;
        int stageRows;
        long stagedDuringRun;

        @Override
        public ImportType type() {
            return ImportType.APPLE_HEALTH;
        }

        @Override
        public ImportResult importFile(long importId, Path file) {
            calls.add(file);
            for (int i = 0; i < stageRows; i++) {
                jdbc.sql("""
                        INSERT INTO import_staging (import_id, metric, source, start_ts, end_ts, value)
                        VALUES (:id, 'hr_bpm', 'apple_watch', now(), now(), 60)
                        """).param("id", importId).update();
            }
            stagedDuringRun = count("SELECT count(*) FROM import_staging");
            if (failWith != null) {
                throw failWith;
            }
            return result;
        }
    }
}
