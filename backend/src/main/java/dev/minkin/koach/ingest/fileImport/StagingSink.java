package dev.minkin.koach.ingest.fileImport;

import java.time.OffsetDateTime;

/** Receives readings accepted by the reader; the real one batches them into import_staging. */
interface StagingSink extends AutoCloseable {

    void add(String metric, String source, OffsetDateTime start, OffsetDateTime end, double value);

    /** Flushes anything still buffered. */
    @Override
    void close();
}
