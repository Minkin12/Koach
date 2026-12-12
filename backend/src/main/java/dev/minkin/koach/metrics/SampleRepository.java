package dev.minkin.koach.metrics;

import dev.minkin.koach.ingest.hae.types.Sample;
import dev.minkin.koach.util.Jdbc;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Types;
import java.util.List;

@Repository
class SampleRepository {

    private final JdbcClient jdbc;
    private final NamedParameterJdbcTemplate batchJdbc;

    private static final String UPSERT = """
            INSERT INTO sample (metric, ts, ts_end, value, source)
            VALUES (:metric, :ts, :tsEnd, :value, :source)
            ON CONFLICT (metric, ts, source) DO UPDATE
            SET value = EXCLUDED.value, ts_end = EXCLUDED.ts_end
            WHERE sample.value IS DISTINCT FROM EXCLUDED.value
            """;

    private static final int CHUNK = 5_000;

    public SampleRepository(JdbcClient jdbc, NamedParameterJdbcTemplate batchJdbc) {
        this.jdbc = jdbc;
        this.batchJdbc = batchJdbc;
    }

    void upsertAll(List<Sample> samples) {
        for (int i = 0; i < samples.size(); i += CHUNK) {
            List<Sample> chunk = samples.subList(i, Math.min(i + CHUNK, samples.size()));
            SqlParameterSource[] params = chunk.stream()
                    .map(SampleRepository::toParams)
                    .toArray(SqlParameterSource[]::new);
            batchJdbc.batchUpdate(UPSERT, params);
        }
    }

    private static SqlParameterSource toParams(Sample s) {
        return new MapSqlParameterSource()
                .addValue("metric", s.metric())
                .addValue("ts", Jdbc.utc(s.ts()), Types.TIMESTAMP_WITH_TIMEZONE) // type needed for nulls
                .addValue("tsEnd", Jdbc.utc(s.tsEnd()), Types.TIMESTAMP_WITH_TIMEZONE)   // type needed for nulls
                .addValue("value", s.value())
                .addValue("source", s.source().getValue());
    }
}
