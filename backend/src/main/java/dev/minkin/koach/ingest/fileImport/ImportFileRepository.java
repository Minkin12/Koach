package dev.minkin.koach.ingest.fileImport;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;

/** SQL for import_file and import_staging. Each method is its own small statement; no long transactions. */
@Repository
class ImportFileRepository {

    private static final String COLUMNS = """
            id, filename, size_bytes, sha256, type, status, rows_imported,
            started_at, finished_at, error, details::text AS details
            """;

    private final JdbcClient db;
    private final RowMapper<ImportFile> mapper;

    ImportFileRepository(JdbcClient db, ObjectMapper objectMapper) {
        this.db = db;
        this.mapper = (rs, rowNum) -> new ImportFile(
                rs.getLong("id"),
                rs.getString("filename"),
                rs.getLong("size_bytes"),
                rs.getString("sha256"),
                ImportType.fromValue(rs.getString("type")),
                ImportStatus.fromValue(rs.getString("status")),
                rs.getLong("rows_imported"),
                instant(rs, "started_at"),
                instant(rs, "finished_at"),
                rs.getString("error"),
                json(objectMapper, rs.getString("details")));
    }

    long insert(String filename, long sizeBytes, String sha256, ImportType type) {
        return db.sql("""
                        INSERT INTO import_file (filename, size_bytes, sha256, type, status)
                        VALUES (:filename, :size, :sha256, :type, 'pending')
                        RETURNING id
                        """)
                .param("filename", filename)
                .param("size", sizeBytes)
                .param("sha256", sha256)
                .param("type", type.getValue())
                .query(Long.class)
                .single();
    }

    /** A failed import of the same content is retried in its existing row. */
    long restart(long id, String filename) {
        db.sql("""
                        UPDATE import_file
                        SET filename = :filename, status = 'pending', rows_imported = 0, error = NULL,
                            details = NULL, started_at = NULL, finished_at = NULL
                        WHERE id = :id
                        """)
                .param("id", id)
                .param("filename", filename)
                .update();
        return id;
    }

    void markRunning(long id) {
        db.sql("UPDATE import_file SET status = 'running', started_at = now() WHERE id = :id")
                .param("id", id)
                .update();
    }

    void markDone(long id, long rowsImported, String detailsJson) {
        db.sql("""
                        UPDATE import_file
                        SET status = 'done', rows_imported = :rows, details = CAST(:details AS jsonb),
                            error = NULL, finished_at = now()
                        WHERE id = :id
                        """)
                .param("id", id)
                .param("rows", rowsImported)
                .param("details", detailsJson)
                .update();
    }

    void markFailed(long id, String error) {
        db.sql("UPDATE import_file SET status = 'failed', error = :error, finished_at = now() WHERE id = :id")
                .param("id", id)
                .param("error", error)
                .update();
    }

    /** Imports left pending/running by a restart or crash. */
    int failUnfinished(String error) {
        return db.sql("""
                        UPDATE import_file SET status = 'failed', error = :error, finished_at = now()
                        WHERE status IN ('pending', 'running')
                        """)
                .param("error", error)
                .update();
    }

    boolean anyUnfinished() {
        return Boolean.TRUE.equals(db.sql(
                        "SELECT EXISTS (SELECT 1 FROM import_file WHERE status IN ('pending', 'running'))")
                .query(Boolean.class)
                .single());
    }

    Optional<ImportFile> findById(long id) {
        return db.sql("SELECT " + COLUMNS + " FROM import_file WHERE id = :id")
                .param("id", id)
                .query(mapper)
                .optional();
    }

    Optional<ImportFile> findBySha256(String sha256) {
        return db.sql("SELECT " + COLUMNS + " FROM import_file WHERE sha256 = :sha256")
                .param("sha256", sha256)
                .query(mapper)
                .optional();
    }

    Optional<ImportFile> findLatestByFilename(String filename) {
        return db.sql("SELECT " + COLUMNS + " FROM import_file WHERE filename = :filename ORDER BY id DESC LIMIT 1")
                .param("filename", filename)
                .query(mapper)
                .optional();
    }

    void deleteStaging(long importId) {
        db.sql("DELETE FROM import_staging WHERE import_id = :id")
                .param("id", importId)
                .update();
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static JsonNode json(ObjectMapper objectMapper, String text) {
        return text == null ? null : objectMapper.readTree(text);
    }
}
