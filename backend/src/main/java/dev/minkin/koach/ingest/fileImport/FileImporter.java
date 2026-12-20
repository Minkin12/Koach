package dev.minkin.koach.ingest.fileImport;

import java.nio.file.Path;

/**
 * Reads one kind of export and writes its data. One implementation per {@link ImportType};
 * ImportService finds them as Spring beans.
 *
 * Called on a background thread under the "import" job lock, outside any transaction:
 * the importer commits its own batches. Throwing marks the import failed; staging rows for
 * {@code importId} are deleted afterwards either way.
 */
public interface FileImporter {

    ImportType type();

    ImportResult importFile(long importId, Path file) throws Exception;
}
