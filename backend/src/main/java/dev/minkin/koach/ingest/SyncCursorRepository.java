package dev.minkin.koach.ingest;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public class SyncCursorRepository {
    private JdbcClient db;

public SyncCursorRepository(JdbcClient db) {
        this.db = db;
    }

    public Optional<String> getCursor(String source) {
        return db.sql("SELECT cursor FROM sync_cursor WHERE source = :source")
                .param("source", source)
                .query(String.class)
                .optional();
    }

    public void upsert(String source, String cursor) {
        db.sql("INSERT INTO sync_cursor (source, cursor) VALUES (:source, :cursor) " +
                "ON CONFLICT (source) DO UPDATE SET cursor = EXCLUDED.cursor")
                .param("source", source)
                .param("cursor", cursor)
                .update();
    }
}
