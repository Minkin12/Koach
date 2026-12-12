package dev.minkin.koach;

import dev.minkin.koach.jobs.JobLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.fail;

/**
 * Base for tests that need the full Spring context and a real Postgres (Testcontainers).
 * All subclasses share one cached context, so the container starts once per test run.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
public abstract class PostgresIntegrationTest {

    @Autowired
    protected JdbcClient jdbc;

    @Autowired
    protected JobLock jobLock;

    /** Empties every table the HAE slice writes to. */
    protected void truncateAll() {
        await("the dispatcher to go idle", Duration.ofSeconds(30), () ->
                jobLock.runExclusive("raw-event-dispatch", Duration.ofMinutes(1), () ->
                        jdbc.sql("TRUNCATE raw_event, sample, sleep_night, workout RESTART IDENTITY CASCADE")
                                .update()));
    }

    protected long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    protected static String fixture(String path) {
        try {
            return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Polls until the condition holds; for work done on async/scheduled threads. */
    protected static void await(String description, Duration timeout, BooleanSupplier condition) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                fail("Timed out after %s waiting for: %s", timeout, description);
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                fail("Interrupted while waiting for: %s", description);
            }
        }
    }
}
