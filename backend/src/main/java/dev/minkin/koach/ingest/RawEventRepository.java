package dev.minkin.koach.ingest;


import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public class RawEventRepository {

    private final JdbcClient db;
    private final ObjectMapper objectMapper;

    private static final RowMapper<RawEvent> RAW_EVENT = (rs, rowNum) -> new RawEvent(
            rs.getLong("id"),
            ExternalSource.fromValue(rs.getString("source")),
            Kind.fromValue(rs.getString("kind")),
            rs.getObject("received_at", OffsetDateTime.class).toInstant(),
            rs.getString("payload"),
            rs.getInt("attempts"));

    public RawEventRepository(JdbcClient db, ObjectMapper objectMapper) {
        this.db = db;
        this.objectMapper = objectMapper;
    }

    public Optional<Long> insertRawEvent(String externalSource, String kind, String payload, String payloadHash) {
        return this.db.sql("""
                        insert into raw_event (source, kind, received_at, payload, payload_hash)
                        values (:externalSource, :kind, now(), :payload::jsonb, :payloadHash)
                        on conflict do nothing
                        returning id
                        """)
                .param("externalSource", externalSource)
                .param("kind", kind)
                .param("payload", payload)
                .param("payloadHash", payloadHash)
                .query(Long.class)
                .optional();

    }

    public List<RawEvent> findPending(int maxAttempts, int batchSize) {
        return this.db.sql("""
                        with pending as (
                            select * from raw_event
                            where processed_at is null and attempts < :maxAttempts
                            order by received_at
                        )
                        select * from pending order by received_at limit :batchSize
                        """)
                .param("maxAttempts", maxAttempts)
                .param("batchSize", batchSize)
                .query(RAW_EVENT)
                .list();
    }

    public void markProcessed(long id) {
        this.db.sql("update raw_event set processed_at = now() where id = :id")
                .param("id", id)
                .update();
    }

    public void markFailed(long id, String error) {
        this.db.sql("update raw_event set attempts = attempts + 1, error = :error where id = :id")
                .param("id", id)
                .param("error", error)
                .update();
    }

}
