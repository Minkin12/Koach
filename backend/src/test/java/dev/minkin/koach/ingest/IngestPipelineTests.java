package dev.minkin.koach.ingest;

import dev.minkin.koach.PostgresIntegrationTest;
import dev.minkin.koach.jobs.JobLock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The whole HAE path: HTTP request → security chain → controller → raw_event →
 * AFTER_COMMIT trigger / dispatcher → handler → domain tables.
 */
class IngestPipelineTests extends PostgresIntegrationTest {

    private static final String URL = "/api/v1/ingest/health-auto-export";
    private static final String TOKEN = "Bearer test-token";            // application-test.yaml
    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    private static final String METRICS = fixture("hae/metrics.json");
    private static final String WORKOUTS = fixture("hae/workouts.json");

    private static final String BAD_UNITS = """
            {"data": {"metrics": [{
              "name": "heart_rate_variability", "units": "s",
              "data": [{"date": "2026-12-10 00:00:00 -0500", "qty": 0.054, "source": "Test’s Apple Watch"}]
            }]}}
            """;

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private RawEventDispatcher dispatcher;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        truncateAll();
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    // ---------- security ----------

    @Test
    void missingTokenIsRejected() throws Exception {
        mvc.perform(post(URL).param("kind", "metrics").contentType(MediaType.APPLICATION_JSON).content(METRICS))
                .andExpect(status().isUnauthorized());
        assertThat(count("SELECT count(*) FROM raw_event")).isZero();
    }

    @Test
    void wrongTokenIsRejected() throws Exception {
        mvc.perform(post(URL).param("kind", "metrics")
                        .header(AUTHORIZATION, "Bearer nope")
                        .contentType(MediaType.APPLICATION_JSON).content(METRICS))
                .andExpect(status().isUnauthorized());
        assertThat(count("SELECT count(*) FROM raw_event")).isZero();
    }

    @Test
    void tokenWithTrailingWhitespaceIsAccepted() throws Exception {
        mvc.perform(post(URL).param("kind", "metrics")
                        .header(AUTHORIZATION, TOKEN + "  ")
                        .contentType(MediaType.APPLICATION_JSON).content(METRICS))
                .andExpect(status().isAccepted());
    }

    // ---------- request validation ----------

    @Test
    void unknownKindIsRejected() throws Exception {
        send("sleep", METRICS).andExpect(status().isBadRequest());
        assertThat(count("SELECT count(*) FROM raw_event")).isZero();
    }

    @Test
    void invalidJsonIsRejected() throws Exception {
        send("metrics", "{not json").andExpect(status().isBadRequest());
        assertThat(count("SELECT count(*) FROM raw_event")).isZero();
    }

    @Test
    void payloadWithoutDataIsRejected() throws Exception {
        send("metrics", "{\"metrics\": []}").andExpect(status().isBadRequest());
        assertThat(count("SELECT count(*) FROM raw_event")).isZero();
    }

    @Test
    void payloadWhereDataIsNotAnObjectIsRejected() throws Exception {
        send("metrics", "{\"data\": []}").andExpect(status().isBadRequest());
        assertThat(count("SELECT count(*) FROM raw_event")).isZero();
    }

    // ---------- storing ----------

    @Test
    void validPayloadIsStoredAsARawEvent() throws Exception {
        send("metrics", METRICS).andExpect(status().isAccepted());

        assertThat(count("SELECT count(*) FROM raw_event")).isEqualTo(1);
        assertThat(jdbc.sql("SELECT source || '/' || kind FROM raw_event").query(String.class).single())
                .isEqualTo("health_auto_export/metrics");
        assertThat(jdbc.sql("SELECT length(payload_hash) FROM raw_event").query(Integer.class).single())
                .as("sha-256 as hex")
                .isEqualTo(64);
    }

    @Test
    void exactResendIsAcceptedButStoredOnce() throws Exception {
        send("metrics", METRICS).andExpect(status().isAccepted());
        send("metrics", METRICS).andExpect(status().isAccepted());

        assertThat(count("SELECT count(*) FROM raw_event")).isEqualTo(1);
    }

    // ---------- processing ----------

    @Test
    void storedMetricsAreProcessedIntoDomainTables() throws Exception {
        send("metrics", METRICS).andExpect(status().isAccepted());

        awaitProcessed(1);
        assertThat(count("SELECT count(*) FROM sample")).isEqualTo(19);
        assertThat(count("SELECT count(*) FROM sleep_night")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM raw_event WHERE error IS NULL")).isEqualTo(1);
    }

    @Test
    void storedWorkoutsAreProcessedIntoDomainTables() throws Exception {
        send("workouts", WORKOUTS).andExpect(status().isAccepted());

        awaitProcessed(1);
        assertThat(count("SELECT count(*) FROM workout")).isEqualTo(3);
    }

    @Test
    void aFailingEventIsMarkedFailedAndOthersStillProcess() throws Exception {
        send("metrics", BAD_UNITS).andExpect(status().isAccepted());
        send("workouts", WORKOUTS).andExpect(status().isAccepted());

        await("the bad event to record its error", TIMEOUT, () -> {
            dispatcher.processPending();
            return count("SELECT count(*) FROM raw_event WHERE error IS NOT NULL") == 1;
        });
        awaitProcessed(1);

        assertThat(jdbc.sql("SELECT error FROM raw_event WHERE kind = 'metrics'").query(String.class).single())
                .contains("hrv_ms");
        assertThat(count("SELECT count(*) FROM raw_event WHERE kind = 'metrics' AND processed_at IS NULL"))
                .as("failed events stay pending for retry")
                .isEqualTo(1);
        assertThat(count("SELECT attempts FROM raw_event WHERE kind = 'metrics'")).isGreaterThanOrEqualTo(1);
        assertThat(count("SELECT count(*) FROM workout")).isEqualTo(3);
        assertThat(count("SELECT count(*) FROM sample")).isZero();
    }

    @Test
    void aFailedEventIsNotRetriedPastMaxAttempts() throws Exception {
        send("metrics", BAD_UNITS).andExpect(status().isAccepted());

        await("the bad event to exhaust its attempts", TIMEOUT, () -> {
            dispatcher.processPending();
            return count("SELECT attempts FROM raw_event") >= 5;
        });
        dispatcher.processPending();
        dispatcher.processPending();

        assertThat(count("SELECT attempts FROM raw_event")).isEqualTo(5);
    }

    // ---------- helpers ----------

    private ResultActions send(String kind, String body) throws Exception {
        return mvc.perform(post(URL)
                .param("kind", kind)
                .header(AUTHORIZATION, TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    /**
     * The AFTER_COMMIT listener normally picks events up on an async thread; calling the
     * dispatcher here as well makes the test independent of that timing (the JobLock keeps
     * the two runs from overlapping).
     */
    private void awaitProcessed(long expected) {
        await(expected + " raw event(s) to be processed", TIMEOUT, () -> {
            dispatcher.processPending();
            return count("SELECT count(*) FROM raw_event WHERE processed_at IS NOT NULL") == expected;
        });
    }
}
