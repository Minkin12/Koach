package dev.minkin.koach.ingest.liftosaur;

import dev.minkin.koach.PostgresIntegrationTest;
import dev.minkin.koach.ingest.ExternalSource;
import dev.minkin.koach.ingest.Kind;
import dev.minkin.koach.ingest.RawEvent;
import dev.minkin.koach.ingest.liftosaur.types.HistoryRecord;
import dev.minkin.koach.ingest.liftosaur.types.LiftosaurWindow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Feeds Liftosaur envelopes (as the sync job stores them) through the handler against a real Postgres.
 * Fixture: src/test/resources/liftosaur/history.json, 40 real workouts, newest first.
 */
class LiftosaurEventHandlerTests extends PostgresIntegrationTest {

    private static final int WORKOUTS = 40;
    private static final int WORKING_SETS = 628;
    private static final int WARMUPS = 227;
    private static final int DISTINCT_EXERCISES = 41;

    // Record ids from the fixture (= workout start in epoch ms)
    private static final String DEC_11 = "1796990899010";
    private static final String DEC_08 = "1796749748215";
    private static final String DEC_07 = "1796644907192";
    private static final String NOV_30 = "1796040558356";

    @Autowired
    private LiftosaurEventHandler handler;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void cleanDatabase() {
        truncateAll();
    }

    // ---------- writing ----------

    @Test
    void backfillEnvelopeWritesEveryWorkoutAndSet() {
        handle(backfill(allRecords()));

        assertThat(count("SELECT count(*) FROM workout WHERE source = 'liftosaur'")).isEqualTo(WORKOUTS);
        assertThat(count("SELECT count(*) FROM exercise_set WHERE NOT is_warmup")).isEqualTo(WORKING_SETS);
        assertThat(count("SELECT count(*) FROM exercise_set WHERE is_warmup")).isEqualTo(WARMUPS);
    }

    @Test
    void workoutFieldsAreMapped() {
        handle(backfill(allRecords()));

        Map<String, Object> w = workoutRow(DEC_11);
        assertThat(w.get("source")).isEqualTo("liftosaur");
        assertThat(w.get("type")).isEqualTo("strength");
        assertThat(w.get("program")).isEqualTo("4-Week Volleyball Tournament Prep");
        assertThat(w.get("day_name")).isEqualTo("Week 4 - Lower Power");
        assertThat(instant(w.get("started_at"))).isEqualTo(Instant.parse("2026-12-11T12:08:19Z"));
        assertThat(instant(w.get("ended_at"))).isEqualTo(Instant.parse("2026-12-11T12:51:45Z"));   // + 2606 s
        assertThat(w.get("effort_score")).isNull();
        assertThat(w.get("energy_kcal")).isNull();
        assertThat(w.get("avg_hr_bpm")).isNull();
    }

    @Test
    void workoutWithoutAProgramStoresNulls() {
        handle(backfill(allRecords()));

        Map<String, Object> adHoc = workoutRow(String.valueOf(CapturedHistory.records().get(16).id()));   // Nov 7
        assertThat(adHoc.get("program")).isNull();
        assertThat(adHoc.get("day_name")).isNull();
    }

    @Test
    void setIndexRunsWarmupsFirstPerExerciseAndContinuesAcrossTheWorkout() {
        handle(backfill(allRecords()));

        // Dec 11: Jump Squat / 1x4 65lb, 1x4 55lb / warmup: 1x4 45lb
        //         Squat      / 2x3 195lb         / warmup: 1x5 95lb
        List<Map<String, Object>> rows = setRows(DEC_11).subList(0, 6);

        assertThat(rows).extracting(r -> r.get("set_index")).containsExactly(0, 1, 2, 3, 4, 5);
        assertThat(rows).extracting(r -> r.get("exercise"))
                .containsExactly("Jump Squat", "Jump Squat", "Jump Squat", "Squat", "Squat", "Squat");
        assertThat(rows).extracting(r -> r.get("is_warmup")).containsExactly(true, false, false, true, false, false);
        assertThat(rows).extracting(r -> r.get("weight_lb"))
                .containsExactly(lb("45.00"), lb("65.00"), lb("55.00"), lb("95.00"), lb("195.00"), lb("195.00"));
        assertThat(rows).extracting(r -> r.get("reps")).containsExactly(4, 4, 4, 5, 3, 3);
    }

    @Test
    void unilateralSetsStoreBothSides() {
        handle(backfill(allRecords()));

        List<Map<String, Object>> curls = setRows(DEC_08).stream()
                .filter(r -> "Bicep Curl".equals(r.get("exercise"))).toList();

        assertThat(curls).hasSize(3).allSatisfy(r -> {
            assertThat(r.get("reps")).isEqualTo(12);
            assertThat(r.get("reps_left")).isEqualTo(12);
            assertThat(r.get("weight_lb")).isEqualTo(lb("27.50"));
            assertThat(r.get("duration_s")).isNull();
            assertThat(r.get("rpe")).isNull();
        });
        assertThat(setRows(DEC_08)).filteredOn(r -> "Face Pull".equals(r.get("exercise")))
                .allSatisfy(r -> assertThat(r.get("reps_left")).isNull());
    }

    @Test
    void everyExerciseNameExistsInTheExerciseTable() {
        handle(backfill(allRecords()));

        assertThat(count("SELECT count(*) FROM exercise")).isEqualTo(DISTINCT_EXERCISES);
        assertThat(count("SELECT count(*) FROM exercise WHERE name = 'Standing Calf Raise, Leverage Machine'"))
                .isEqualTo(1);
        assertThat(count("SELECT count(*) FROM exercise WHERE primary_muscle IS NOT NULL"))
                .as("muscles are mapped later, in layer 2")
                .isZero();
    }

    // ---------- idempotency and edits ----------

    @Test
    void replayingTheSameEnvelopeChangesNothing() {
        handle(backfill(allRecords()));
        List<Long> idsBefore = workoutIds();

        handle(backfill(allRecords()));

        assertThat(workoutIds()).isEqualTo(idsBefore);
        assertThat(count("SELECT count(*) FROM exercise_set")).isEqualTo(WORKING_SETS + WARMUPS);
        assertThat(count("SELECT count(*) FROM exercise")).isEqualTo(DISTINCT_EXERCISES);
    }

    @Test
    void theSameWorkoutInABackfillPageAndAWindowIsStoredOnce() {
        handle(backfill(allRecords()));
        handle(window(LocalDate.of(2026, 11, 28), recordsSince("2026-11-28")));

        assertThat(count("SELECT count(*) FROM workout")).isEqualTo(WORKOUTS);
        assertThat(count("SELECT count(*) FROM exercise_set")).isEqualTo(WORKING_SETS + WARMUPS);
    }

    @Test
    void anEditedWorkoutReplacesItsSets() {
        handle(backfill(allRecords()));
        long setsBefore = setCount(DEC_11);

        // Delete the Pallof Press line (3 sets) and correct the squat weight, as if edited in the app.
        List<HistoryRecord> edited = edit(allRecords(), DEC_11, text -> text
                .replace("  Pallof Press / 3x12 25lb / target: 3x12 25lb 60s\n", "")
                .replace("Squat / 2x3 195lb", "Squat / 2x3 200lb"));
        handle(backfill(edited));

        assertThat(count("SELECT count(*) FROM workout")).isEqualTo(WORKOUTS);
        assertThat(setCount(DEC_11)).isEqualTo(setsBefore - 3);
        assertThat(setRows(DEC_11)).noneMatch(r -> "Pallof Press".equals(r.get("exercise")));
        assertThat(setRows(DEC_11)).filteredOn(r -> "Squat".equals(r.get("exercise")) && !(Boolean) r.get("is_warmup"))
                .extracting(r -> r.get("weight_lb")).containsOnly(lb("200.00"));
        assertThat(setRows(DEC_11)).extracting(r -> r.get("set_index"))
                .as("indexes stay contiguous after the edit")
                .containsExactlyElementsOf(range((int) setsBefore - 3));
    }

    @Test
    void aRenamedProgramDayIsUpdated() {
        handle(backfill(allRecords()));

        handle(backfill(edit(allRecords(), DEC_11,
                text -> text.replace("dayName: \"Week 4 - Lower Power\"", "dayName: \"Week 4 - Lower Power (moved)\""))));

        assertThat(workoutRow(DEC_11).get("day_name")).isEqualTo("Week 4 - Lower Power (moved)");
    }

    // ---------- deletions ----------

    @Test
    void aWorkoutMissingFromTheWindowIsDeleted() {
        handle(backfill(allRecords()));

        // Window from Nov 30: the cutoff is Dec 1 00:00 Eastern. Dec 7 was deleted in the app.
        handle(window(LocalDate.of(2026, 11, 30), without(recordsSince("2026-11-30"), DEC_07)));

        assertThat(count("SELECT count(*) FROM workout")).isEqualTo(WORKOUTS - 1);
        assertThat(count("SELECT count(*) FROM workout WHERE external_id = '" + DEC_07 + "'")).isZero();
        assertThat(count("SELECT count(*) FROM exercise_set s LEFT JOIN workout w ON w.id = s.workout_id WHERE w.id IS NULL"))
                .as("sets go with their workout")
                .isZero();
    }

    @Test
    void workoutsBeforeTheCutoffAreNeverDeleted() {
        handle(backfill(allRecords()));

        // Nov 30 12:09 UTC is inside the window but before the 1-day safety margin; missing it is not a delete.
        handle(window(LocalDate.of(2026, 11, 30), without(recordsSince("2026-11-30"), NOV_30)));

        assertThat(count("SELECT count(*) FROM workout")).isEqualTo(WORKOUTS);
    }

    @Test
    void workoutsOutsideTheWindowAreNeverDeleted() {
        handle(backfill(allRecords()));

        handle(window(LocalDate.of(2026, 12, 5), recordsSince("2026-12-05")));

        assertThat(count("SELECT count(*) FROM workout")).isEqualTo(WORKOUTS);
    }

    @Test
    void anEmptyWindowDeletesNothing() {
        handle(backfill(allRecords()));

        handle(window(LocalDate.of(2026, 11, 12), List.of()));

        assertThat(count("SELECT count(*) FROM workout")).isEqualTo(WORKOUTS);
    }

    @Test
    void aBackfillPageNeverDeletes() {
        handle(backfill(allRecords()));

        handle(backfill(allRecords().subList(0, 1)));

        assertThat(count("SELECT count(*) FROM workout")).isEqualTo(WORKOUTS);
    }

    @Test
    void deletionOnlyTouchesLiftosaurWorkouts() {
        jdbc.sql("""
                INSERT INTO workout (source, external_id, started_at, ended_at, type)
                VALUES ('apple_watch', 'WALK-1', '2026-12-10T17:00:00Z', '2026-12-10T17:45:00Z', 'Outdoor Walk')
                """).update();

        handle(window(LocalDate.of(2026, 11, 30), recordsSince("2026-11-30")));

        assertThat(count("SELECT count(*) FROM workout WHERE source = 'apple_watch'")).isEqualTo(1);
    }

    // ---------- failures ----------

    @Test
    void anUnparsableRecordFailsTheWholeEvent() {
        List<HistoryRecord> records = new ArrayList<>(allRecords().subList(0, 3));
        records.add(new HistoryRecord(1L, "2026-12-12T10:00:00Z / exercises: {\n  Squat / 3x5 185lbs\n}"));

        // Same transaction boundary as RawEventProcessor: nothing from the event may stick.
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> handler.handle(backfill(records))))
                .isInstanceOf(LiftosaurHistoryParseException.class)
                .hasMessageContaining("185lbs");

        assertThat(count("SELECT count(*) FROM workout")).isZero();
        assertThat(count("SELECT count(*) FROM exercise_set")).isZero();
    }

    @Test
    void anUnexpectedKindIsRejected() {
        RawEvent event = new RawEvent(1L, ExternalSource.LIFTOSAUR, Kind.METRICS, Instant.now(),
                json(new LiftosaurWindow(null, allRecords())), 0);

        assertThatThrownBy(() -> handler.handle(event)).isInstanceOf(IllegalStateException.class);
        assertThat(count("SELECT count(*) FROM workout")).isZero();
    }

    @Test
    void handlesTheLiftosaurSource() {
        assertThat(handler.source()).isEqualTo(ExternalSource.LIFTOSAUR);
    }

    // ---------- helpers ----------

    private void handle(RawEvent event) {
        handler.handle(event);
    }

    private RawEvent backfill(List<HistoryRecord> records) {
        return event(new LiftosaurWindow(null, records));
    }

    private RawEvent window(LocalDate start, List<HistoryRecord> records) {
        return event(new LiftosaurWindow(start, records));
    }

    private RawEvent event(LiftosaurWindow window) {
        return new RawEvent(1L, ExternalSource.LIFTOSAUR, Kind.HISTORY, Instant.now(), json(window), 0);
    }

    private String json(LiftosaurWindow window) {
        return objectMapper.writeValueAsString(window);
    }

    private static List<HistoryRecord> allRecords() {
        return CapturedHistory.records().stream().map(r -> new HistoryRecord(r.id(), r.text())).toList();
    }

    /** Records whose text starts on or after the given date (the fixture's timestamps are UTC). */
    private static List<HistoryRecord> recordsSince(String isoDate) {
        return allRecords().stream().filter(r -> r.text().substring(0, 10).compareTo(isoDate) >= 0).toList();
    }

    private static List<HistoryRecord> without(List<HistoryRecord> records, String externalId) {
        Predicate<HistoryRecord> keep = r -> !String.valueOf(r.id()).equals(externalId);
        return records.stream().filter(keep).toList();
    }

    private static List<HistoryRecord> edit(List<HistoryRecord> records, String externalId,
                                            java.util.function.UnaryOperator<String> change) {
        return records.stream()
                .map(r -> String.valueOf(r.id()).equals(externalId) ? new HistoryRecord(r.id(), change.apply(r.text())) : r)
                .toList();
    }

    private Map<String, Object> workoutRow(String externalId) {
        return jdbc.sql("SELECT * FROM workout WHERE source = 'liftosaur' AND external_id = :id")
                .param("id", externalId).query().singleRow();
    }

    private List<Map<String, Object>> setRows(String externalId) {
        return jdbc.sql("""
                SELECT s.* FROM exercise_set s JOIN workout w ON w.id = s.workout_id
                WHERE w.source = 'liftosaur' AND w.external_id = :id
                ORDER BY s.set_index
                """).param("id", externalId).query().listOfRows();
    }

    private long setCount(String externalId) {
        return setRows(externalId).size();
    }

    private List<Long> workoutIds() {
        return jdbc.sql("SELECT id FROM workout ORDER BY external_id").query(Long.class).list();
    }

    private static List<Integer> range(int size) {
        return java.util.stream.IntStream.range(0, size).boxed().toList();
    }

    private static BigDecimal lb(String value) {
        return new BigDecimal(value);
    }

    private static Instant instant(Object timestamptz) {
        return timestamptz instanceof OffsetDateTime odt ? odt.toInstant() : ((java.sql.Timestamp) timestamptz).toInstant();
    }
}
