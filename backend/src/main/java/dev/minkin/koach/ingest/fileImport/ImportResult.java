package dev.minkin.koach.ingest.fileImport;

import java.util.Map;

/**
 * What an importer did.
 *
 * @param rowsImported rows written to domain tables
 * @param details      stored as import_file.details (cutoffs used, counts per metric, skipped counts)
 */
public record ImportResult(long rowsImported, Map<String, Object> details) {

    public ImportResult {
        details = details == null ? Map.of() : Map.copyOf(details);
    }
}
