package dev.minkin.koach.ingest.fileImport;

import tools.jackson.databind.JsonNode;

import java.time.Instant;

/** One import_file row: a file that was (or is being) imported, identified by its content hash. */
public record ImportFile(
        long id,
        String filename,
        long sizeBytes,
        String sha256,
        ImportType type,
        ImportStatus status,
        long rowsImported,
        Instant startedAt,
        Instant finishedAt,
        String error,
        JsonNode details) {
}
