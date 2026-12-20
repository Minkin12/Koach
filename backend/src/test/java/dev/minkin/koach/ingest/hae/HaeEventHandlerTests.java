package dev.minkin.koach.ingest.hae;

import dev.minkin.koach.PostgresIntegrationTest;
import dev.minkin.koach.ingest.ExternalSource;
import dev.minkin.koach.ingest.Kind;
import dev.minkin.koach.ingest.RawEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

/**
 * Replays captured (trimmed, anonymized) Health Auto Export payloads through the handler
 * against a real Postgres and checks what lands in the domain tables.
 */
class HaeEventHandlerTests extends PostgresIntegrationTest {

    private static final String METRICS = fixture("hae/metrics.json");
    private static final String WORKOUTS = fixture("hae/workouts.json");

    /**
     * Unique (metric, ts, source) keys in metrics.json: 3 HR (one in-batch collision) + 2 HRV + 1 RHR
     * + 3 steps + 3 active energy + 2 dietary energy + 2 protein + 1 wrist temp + 2 respiratory.
     */
    private static final long METRICS_SAMPLES = 19;

    @Autowired
    private HaeEventHandler handler;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void cleanDatabase() {
        truncateAll();
    }

    // ---------- metrics ----------

    @Test
    void metricsPayloadWritesSamplesAndSleep() {
        handler.handle(event(Kind.METRICS, METRICS));

        assertThat(count("SELECT count(*) FROM sample")).isEqualTo(METRICS_SAMPLES);
        assertThat(count("SELECT count(*) FROM sleep_night")).isEqualTo(1);

        Map<String, Long> perMetric = Map.of(
                "hr_bpm", 3L, "hrv_ms", 2L, "rhr_bpm", 1L, "steps", 3L, "active_kcal", 3L,
                "dietary_kcal", 2L, "protein_g", 2L, "wrist_temp_c", 1L, "resp_rate", 2L);
        perMetric.forEach((metric, expected) ->
                assertThat(count("SELECT count(*) FROM sample WHERE metric = '" + metric + "'"))
                        .as("samples for %s", metric)
                        .isEqualTo(expected));
    }

    @Test
    void unmappedMetricsAreSkipped() {
        handler.handle(event(Kind.METRICS, METRICS));

        assertThat(count("SELECT count(*) FROM sample WHERE metric NOT IN ("
                + "'hr_bpm','hrv_ms','rhr_bpm','steps','active_kcal','dietary_kcal','protein_g','wrist_temp_c','resp_rate')"))
                .as("walking_speed is not in the mapping table")
                .isZero();
    }

    @Test
    void timestampsAreStoredAsUtcInstants() {
        handler.handle(event(Kind.METRICS, METRICS));

        // "2026-12-10 00:04:00 -0500" == 05:04 UTC
        assertThat(sampleValue("rhr_bpm", Instant.parse("2026-12-10T05:04:00Z"))).isEqualTo(58.0);
    }

    @Test
    void heartRateStoresTheMinuteAverage() {
        handler.handle(event(Kind.METRICS, METRICS));

        assertThat(sampleValue("hr_bpm", Instant.parse("2026-12-10T05:05:00Z"))).isEqualTo(60.5);
    }

    @Test
    void sourcesCollapsingToTheSameKeyKeepTheLastValue() {
        // 00:06 appears twice: "Bluetooth Device | Watch" (Avg 62) then "Watch" (Avg 63).
        // Both canonicalize to apple_watch; the writer dedupes before the batch, last one wins.
        handler.handle(event(Kind.METRICS, METRICS));

        assertThat(count("SELECT count(*) FROM sample WHERE metric = 'hr_bpm' AND ts = '2026-12-10T05:06:00Z'"))
                .isEqualTo(1);
        assertThat(sampleValue("hr_bpm", Instant.parse("2026-12-10T05:06:00Z"))).isEqualTo(63.0);
    }

    @Test
    void sourcesAreCanonical() {
        handler.handle(event(Kind.METRICS, METRICS));

        assertThat(jdbc.sql("SELECT DISTINCT source FROM sample ORDER BY source").query(String.class).list())
                .containsExactly("apple_watch", "iphone", "myfitnesspal");
        assertThat(jdbc.sql("SELECT DISTINCT source FROM sample WHERE metric = 'dietary_kcal'").query(String.class).list())
                .containsExactly("myfitnesspal");
    }

    @Test
    void wristTemperatureIsStoredInCelsius() {
        handler.handle(event(Kind.METRICS, METRICS));

        Double celsius = jdbc.sql("SELECT value FROM sample WHERE metric = 'wrist_temp_c'")
                .query(Double.class).single();
        assertThat(celsius).isCloseTo(37.0, within(1e-6));
    }

    @Test
    void aSleepNightWithoutInBedTimesIsStoredWithNulls() {
        String payload = """
                {"data": {"metrics": [{"name": "sleep_analysis", "units": "hr", "data": [{
                  "date": "2026-12-11 00:00:00 -0500", "source": "Test’s Apple Watch",
                  "sleepStart": "2026-12-10 23:30:00 -0500", "sleepEnd": "2026-12-11 06:30:00 -0500",
                  "totalSleep": 7.0, "core": 4.0, "deep": 1.0, "rem": 2.0, "awake": 0.1
                }]}]}}
                """;

        handler.handle(event(Kind.METRICS, payload));

        Map<String, Object> night = jdbc.sql("SELECT * FROM sleep_night WHERE night = '2026-12-11'").query().singleRow();
        assertThat(night.get("in_bed_start")).isNull();
        assertThat(night.get("in_bed_end")).isNull();
        assertThat(decimal(night.get("total_h"))).isEqualTo(7.0);
    }

    @Test
    void sleepNightIsStoredWithAllStages() {
        handler.handle(event(Kind.METRICS, METRICS));

        Map<String, Object> night = jdbc.sql("SELECT * FROM sleep_night").query().singleRow();

        assertThat(night.get("night")).isEqualTo(java.sql.Date.valueOf(LocalDate.of(2026, 12, 10)));
        assertThat(night.get("source")).isEqualTo("apple_watch");
        assertThat(instant(night.get("sleep_start"))).isEqualTo(Instant.parse("2026-12-10T04:01:31Z"));
        assertThat(instant(night.get("sleep_end"))).isEqualTo(Instant.parse("2026-12-10T11:52:10Z"));
        assertThat(decimal(night.get("total_h"))).isCloseTo(7.82, within(0.005));
        assertThat(decimal(night.get("core_h"))).isCloseTo(4.71, within(0.005));
        assertThat(decimal(night.get("deep_h"))).as("deep sleep hours").isCloseTo(1.01, within(0.005));
        assertThat(decimal(night.get("rem_h"))).isCloseTo(2.10, within(0.005));
        assertThat(decimal(night.get("awake_h"))).isCloseTo(0.02, within(0.005));
    }

    @Test
    void replayingTheSameMetricsPayloadCreatesNoDuplicates() {
        handler.handle(event(Kind.METRICS, METRICS));
        handler.handle(event(Kind.METRICS, METRICS));

        assertThat(count("SELECT count(*) FROM sample")).isEqualTo(METRICS_SAMPLES);
        assertThat(count("SELECT count(*) FROM sleep_night")).isEqualTo(1);
    }

    @Test
    void aChangedValueForTheSameMinuteUpdatesTheSample() {
        handler.handle(event(Kind.METRICS, METRICS));

        // A later export of the same meal with an edited value (e.g. fixed in MyFitnessPal).
        JsonNode tree = objectMapper.readTree(METRICS);
        for (JsonNode metric : tree.path("data").path("metrics")) {
            if ("dietary_energy".equals(metric.path("name").asString())) {
                ((ObjectNode) metric.path("data").get(1)).put("qty", 950);
            }
        }
        handler.handle(event(Kind.METRICS, objectMapper.writeValueAsString(tree)));

        assertThat(count("SELECT count(*) FROM sample")).isEqualTo(METRICS_SAMPLES);
        assertThat(sampleValue("dietary_kcal", Instant.parse("2026-12-10T17:39:00Z"))).isEqualTo(950.0);
    }

    @Test
    void unexpectedUnitsFailTheEventAndWriteNothing() {
        String hrvInSeconds = """
                {"data": {"metrics": [{
                  "name": "heart_rate_variability", "units": "s",
                  "data": [{"date": "2026-12-10 00:00:00 -0500", "qty": 0.054, "source": "Test’s Apple Watch"}]
                }]}}
                """;

        assertThatThrownBy(() -> handler.handle(event(Kind.METRICS, hrvInSeconds)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("hrv_ms");
        assertThat(count("SELECT count(*) FROM sample")).isZero();
    }

    @Test
    void emptyMetricsPayloadIsANoOp() {
        handler.handle(event(Kind.METRICS, "{\"data\": {\"metrics\": []}}"));
        handler.handle(event(Kind.METRICS, "{\"data\": {}}"));

        assertThat(count("SELECT count(*) FROM sample")).isZero();
    }

    // ---------- workouts ----------

    @Test
    void workoutsPayloadWritesEveryWorkout() {
        handler.handle(event(Kind.WORKOUTS, WORKOUTS));

        assertThat(count("SELECT count(*) FROM workout")).isEqualTo(3);
    }

    @Test
    void workoutsLiftosaurStartedOnTheWatchAreTheWatchs() {
        handler.handle(event(Kind.WORKOUTS, WORKOUTS));

        Map<String, Object> lift = jdbc.sql("SELECT * FROM workout WHERE external_id = 'LIFTOSAUR-SESSION-1'")
                .query().singleRow();

        // Liftosaur's API row has the sets; this one has what the watch measured.
        assertThat(lift.get("source")).isEqualTo("apple_watch");
        assertThat(lift.get("type")).isEqualTo("Traditional Strength Training");
        assertThat(decimal(lift.get("energy_kcal"))).isCloseTo(250.0, within(0.05));
    }

    @Test
    void workoutSummaryFieldsAreMapped() {
        handler.handle(event(Kind.WORKOUTS, WORKOUTS));

        Map<String, Object> walk = jdbc.sql("SELECT * FROM workout WHERE external_id = :id")
                .param("id", "BFB238E7-266E-4FD4-B709-0175800ADC91")
                .query().singleRow();

        assertThat(walk.get("source")).isEqualTo("apple_watch");
        assertThat(walk.get("type")).isEqualTo("Outdoor Walk");
        assertThat(instant(walk.get("started_at"))).isEqualTo(Instant.parse("2026-12-09T17:16:06Z"));
        assertThat(instant(walk.get("ended_at"))).isEqualTo(Instant.parse("2026-12-09T18:01:14Z"));
        assertThat(decimal(walk.get("effort_score"))).isEqualTo(3.0);
        assertThat(decimal(walk.get("energy_kcal"))).isCloseTo(171.8, within(0.05));
        assertThat(decimal(walk.get("avg_hr_bpm"))).isCloseTo(119.9, within(0.05));
    }

    @Test
    void replayingTheSameWorkoutsPayloadCreatesNoDuplicates() {
        handler.handle(event(Kind.WORKOUTS, WORKOUTS));
        handler.handle(event(Kind.WORKOUTS, WORKOUTS));

        assertThat(count("SELECT count(*) FROM workout")).isEqualTo(3);
    }

    @Test
    void aLaterEffortRatingUpdatesTheExistingWorkout() {
        handler.handle(event(Kind.WORKOUTS, WORKOUTS));

        // You rate the walk again in the Fitness app; the next export carries the new score.
        JsonNode tree = objectMapper.readTree(WORKOUTS);
        ((ObjectNode) tree.path("data").path("workouts").get(0).path("effortScore")).put("qty", 5);
        handler.handle(event(Kind.WORKOUTS, objectMapper.writeValueAsString(tree)));

        assertThat(count("SELECT count(*) FROM workout")).isEqualTo(3);
        Double effort = jdbc.sql("SELECT effort_score FROM workout WHERE external_id = :id")
                .param("id", "BFB238E7-266E-4FD4-B709-0175800ADC91")
                .query(Double.class).single();
        assertThat(effort).isEqualTo(5.0);
    }

    @Test
    void workoutWithoutEffortScoreStoresNull() {
        JsonNode tree = objectMapper.readTree(WORKOUTS);
        ((ObjectNode) tree.path("data").path("workouts").get(1)).remove("effortScore");
        handler.handle(event(Kind.WORKOUTS, objectMapper.writeValueAsString(tree)));

        Map<String, Object> elliptical = jdbc.sql("SELECT effort_score FROM workout WHERE external_id = :id")
                .param("id", "0CD7CAFB-E33A-40A2-BDBE-E1D9690EC662")
                .query().singleRow();
        assertThat(elliptical).containsKey("effort_score");
        assertThat(elliptical.get("effort_score")).isNull();
    }

    // ---------- helpers ----------

    private static RawEvent event(Kind kind, String payload) {
        return new RawEvent(1L, ExternalSource.HEALTH_AUTO_EXPORT, kind, Instant.now(), payload, 0);
    }

    private Double sampleValue(String metric, Instant ts) {
        return jdbc.sql("SELECT value FROM sample WHERE metric = :metric AND ts = :ts")
                .param("metric", metric)
                .param("ts", OffsetDateTime.ofInstant(ts, java.time.ZoneOffset.UTC))
                .query(Double.class)
                .single();
    }

    private static Instant instant(Object timestamptz) {
        if (timestamptz instanceof OffsetDateTime odt) {
            return odt.toInstant();
        }
        return ((java.sql.Timestamp) timestamptz).toInstant();
    }

    private static double decimal(Object numeric) {
        return ((Number) numeric).doubleValue();
    }
}
