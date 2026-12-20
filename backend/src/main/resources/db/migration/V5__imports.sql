-- What an import did: cutoffs used, rows per metric, skipped counts.
ALTER TABLE import_file ADD COLUMN details jsonb;

-- Landing area for raw readings during an import; aggregated into sample, then deleted.
-- UNLOGGED: skips the write-ahead log (much faster bulk inserts) and comes back empty after a crash,
-- which is fine here: a crashed import is marked failed and rerun. Never use UNLOGGED for real records.
CREATE UNLOGGED TABLE import_staging
(
    import_id bigint           NOT NULL REFERENCES import_file (id) ON DELETE CASCADE,
    metric    text             NOT NULL,
    source    text             NOT NULL,
    start_ts  timestamptz      NOT NULL,
    end_ts    timestamptz      NOT NULL,
    value     double precision NOT NULL
);
CREATE INDEX import_staging_metric ON import_staging (import_id, metric);
