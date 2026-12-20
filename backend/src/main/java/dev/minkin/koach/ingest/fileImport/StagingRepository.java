package dev.minkin.koach.ingest.fileImport;

import dev.minkin.koach.util.Jdbc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** import_staging in, sample out. The SQL (and why ingest writes sample here) is in {@link StagingSql}. */
@Repository
class StagingRepository {

    static final int BATCH_SIZE = 5_000;

    private final JdbcClient db;
    private final JdbcTemplate jdbcTemplate;

    StagingRepository(JdbcClient db, JdbcTemplate jdbcTemplate) {
        this.db = db;
        this.jdbcTemplate = jdbcTemplate;
    }

    /** Batches readings into import_staging; each batch commits on its own (no long transaction). */
    StagingSink sink(long importId) {
        return new StagingSink() {
            private final List<Object[]> batch = new ArrayList<>(BATCH_SIZE);

            @Override
            public void add(String metric, String source, OffsetDateTime start, OffsetDateTime end, double value) {
                batch.add(new Object[]{importId, metric, source, start, end, value});
                if (batch.size() == BATCH_SIZE) {
                    flush();
                }
            }

            @Override
            public void close() {
                flush();
            }

            private void flush() {
                if (!batch.isEmpty()) {
                    jdbcTemplate.batchUpdate(StagingSql.INSERT_STAGING, batch, new int[]{
                            Types.BIGINT, Types.VARCHAR, Types.VARCHAR,
                            Types.TIMESTAMP_WITH_TIMEZONE, Types.TIMESTAMP_WITH_TIMEZONE, Types.DOUBLE});
                    batch.clear();
                }
            }
        };
    }

    /** Metric → earliest stored ts; metrics with no stored data are absent. */
    Map<String, Instant> cutoffs(Collection<String> metrics) {
        Map<String, Instant> cutoffs = new HashMap<>();
        db.sql(StagingSql.CUTOFFS)
                .param("metrics", metrics)
                .query((rs, n) -> cutoffs.put(rs.getString("metric"), rs.getObject("cutoff", OffsetDateTime.class).toInstant()))
                .list();
        return cutoffs;
    }

    /** Earliest stored night, or null if there is none yet. */
    LocalDate sleepCutoff() {
        return db.sql(StagingSql.SLEEP_CUTOFF).query(LocalDate.class).optional().orElse(null);
    }

    /** Earliest stored Apple Watch workout start, or null if there is none yet. */
    Instant workoutCutoff() {
        return db.sql(StagingSql.WORKOUT_CUTOFF).query(OffsetDateTime.class).optional()
                .map(OffsetDateTime::toInstant).orElse(null);
    }

    /** Aggregates one metric's staged readings into sample; returns the number of rows inserted. */
    int aggregate(long importId, String metric, AppleHealthTypes.Aggregation aggregation, Instant cutoff) {
        return db.sql(StagingSql.forAggregation(aggregation))
                .param("id", importId)
                .param("metric", metric)
                .param("cutoff", Jdbc.utc(cutoff), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }
}
