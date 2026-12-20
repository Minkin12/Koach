package dev.minkin.koach.ingest.fileImport;

/**
 * SQL for import_staging → sample. Kept free of Spring so the statements can be run and checked on their own.
 *
 * Exception to "modules only write their own tables": the aggregation is one set-based INSERT … SELECT from
 * ingest's staging table into metrics' sample table. Doing it through SampleWriter would mean pulling millions
 * of rows into Java and back. The statements only ever add rows (ON CONFLICT DO NOTHING) with the same metric
 * names, units and source values HAE uses.
 */
final class StagingSql {

    private StagingSql() {}

    static final String INSERT_STAGING = """
            INSERT INTO import_staging (import_id, metric, source, start_ts, end_ts, value)
            VALUES (?, ?, ?, ?, ?, ?)
            """;

    /** Earliest stored timestamp per metric = where HAE coverage starts. */
    static final String CUTOFFS = """
            SELECT metric, min(ts) AS cutoff FROM sample WHERE metric IN (:metrics) GROUP BY metric
            """;

    /** First night already stored (HAE's); nights from then on are left to HAE. Read-only. */
    static final String SLEEP_CUTOFF = "SELECT min(night) FROM sleep_night";

    /** First Apple Watch workout already stored (HAE's); workouts from then on are left to HAE. Read-only. */
    static final String WORKOUT_CUTOFF = "SELECT min(started_at) FROM workout WHERE source = 'apple_watch'";

    /** Readings in this import, for one metric, before its cutoff (no cutoff = everything). */
    private static final String READINGS = """
            SELECT source, value, start_ts, end_ts
            FROM import_staging
            WHERE import_id = :id AND metric = :metric
              AND start_ts < COALESCE(CAST(:cutoff AS timestamptz), 'infinity')
            """;

    /** Each reading truncated to its minute; two in one minute (same source) are averaged. */
    static final String AGGREGATE_EACH = """
            WITH readings AS (%s)
            INSERT INTO sample (metric, ts, value, source)
            SELECT :metric, date_trunc('minute', start_ts), avg(value), source
            FROM readings
            GROUP BY date_trunc('minute', start_ts), source
            ON CONFLICT (metric, ts, source) DO NOTHING
            """.formatted(READINGS);

    /** Average per minute and source, then keep only the highest-priority source in each minute. */
    static final String AGGREGATE_AVERAGE_ONE_SOURCE = """
            WITH readings AS (%s),
            per_source AS (
                SELECT date_trunc('minute', start_ts) AS ts, source, avg(value) AS value
                FROM readings
                GROUP BY 1, 2
            ),
            ranked AS (
                SELECT ts, source, value,
                       row_number() OVER (PARTITION BY ts ORDER BY array_position(%s, source)) AS rnk
                FROM per_source
            )
            INSERT INTO sample (metric, ts, value, source)
            SELECT :metric, ts, value, source FROM ranked WHERE rnk = 1
            ON CONFLICT (metric, ts, source) DO NOTHING
            """.formatted(READINGS, AppleHealthTypes.priorityArray());

    /**
     * Spreads each reading evenly over the minutes it covers (a 5-minute step record adds a fifth to each),
     * then sums per minute and source. Instant readings (start = end, e.g. a meal) cover one minute.
     * Minutes at or after the cutoff are dropped: a reading that starts before it can reach past it.
     */
    private static final String SPREAD = """
            readings AS (%s),
            spans AS (
                SELECT source, value,
                       date_trunc('minute', start_ts) AS first_minute,
                       date_trunc('minute', greatest(end_ts - interval '1 second', start_ts)) AS last_minute
                FROM readings
            ),
            minutes AS (
                SELECT m AS ts, source,
                       value / (extract(epoch FROM last_minute - first_minute) / 60 + 1) AS part
                FROM spans, generate_series(first_minute, last_minute, interval '1 minute') AS m
            ),
            per_source AS (
                SELECT ts, source, sum(part) AS value
                FROM minutes
                WHERE ts < COALESCE(CAST(:cutoff AS timestamptz), 'infinity')
                GROUP BY ts, source
            )""".formatted(READINGS);

    /** Sum per minute and source, every source kept (nutrition: MyFitnessPal and Cal AI stored separately). */
    static final String AGGREGATE_SUM = """
            WITH %s
            INSERT INTO sample (metric, ts, value, source)
            SELECT :metric, ts, value, source FROM per_source
            ON CONFLICT (metric, ts, source) DO NOTHING
            """.formatted(SPREAD);

    /** Sum per minute and source, then keep only the highest-priority source (watch and phone both count steps). */
    static final String AGGREGATE_SUM_ONE_SOURCE = """
            WITH %s,
            ranked AS (
                SELECT ts, source, value,
                       row_number() OVER (PARTITION BY ts ORDER BY array_position(%s, source)) AS rnk
                FROM per_source
            )
            INSERT INTO sample (metric, ts, value, source)
            SELECT :metric, ts, value, source FROM ranked WHERE rnk = 1
            ON CONFLICT (metric, ts, source) DO NOTHING
            """.formatted(SPREAD, AppleHealthTypes.priorityArray());

    static String forAggregation(AppleHealthTypes.Aggregation aggregation) {
        return switch (aggregation) {
            case EACH -> AGGREGATE_EACH;
            case AVERAGE_ONE_SOURCE -> AGGREGATE_AVERAGE_ONE_SOURCE;
            case SUM -> AGGREGATE_SUM;
            case SUM_ONE_SOURCE -> AGGREGATE_SUM_ONE_SOURCE;
        };
    }
}
