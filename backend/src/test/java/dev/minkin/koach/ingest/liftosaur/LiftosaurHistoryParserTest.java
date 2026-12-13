package dev.minkin.koach.ingest.liftosaur;

import dev.minkin.koach.ingest.liftosaur.types.LiftosaurExercise;
import dev.minkin.koach.ingest.liftosaur.types.LiftosaurSet;
import dev.minkin.koach.ingest.liftosaur.types.LiftosaurWorkout;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LiftosaurHistoryParserTest {

    private final LiftosaurHistoryParser parser = new LiftosaurHistoryParser();

    /** A minimal valid record around the given exercise lines. */
    private static String workout(String... exerciseLines) {
        return "2026-03-01 10:00:00 +00:00 / duration: 60s / exercises: {\n  "
                + String.join("\n  ", exerciseLines)
                + "\n}";
    }

    private List<LiftosaurSet> sets(String exerciseLine) {
        return parser.parse(workout(exerciseLine)).exercises().getFirst().sets();
    }

    private LiftosaurSet onlySet(String exerciseLine) {
        List<LiftosaurSet> sets = sets(exerciseLine);
        assertEquals(1, sets.size(), "expected exactly one set");
        return sets.getFirst();
    }

    private static BigDecimal lb(String value) {
        return new BigDecimal(value);
    }

    // =====================================================================================
    // The real history: every record parses and the totals and invariants hold
    // =====================================================================================

    @Nested
    class CapturedRecords {

        private final List<LiftosaurWorkout> workouts =
                CapturedHistory.records().stream().map(r -> parser.parse(r.text())).toList();

        @Test
        void everyRecordParses() {
            assertEquals(40, workouts.size());
        }

        @Test
        void totalsMatchTheFixture() {
            List<LiftosaurExercise> exercises = workouts.stream().flatMap(w -> w.exercises().stream()).toList();
            assertAll(
                    () -> assertEquals(216, exercises.size(), "exercises"),
                    () -> assertEquals(628, exercises.stream().mapToInt(e -> e.sets().size()).sum(), "working sets"),
                    () -> assertEquals(227, exercises.stream().mapToInt(e -> e.warmups().size()).sum(), "warmups"));
        }

        @Test
        void startTimeMatchesTheRecordId() {
            // Liftosaur's id is the workout start in epoch ms; the header has whole seconds.
            for (CapturedHistory.Record record : CapturedHistory.records()) {
                LiftosaurWorkout w = parser.parse(record.text());
                assertEquals(record.id() / 1000, w.startedAt().getEpochSecond(), "record " + record.id());
            }
        }

        @Test
        void everyWorkoutHasADurationAndEndsAfterItStarts() {
            for (LiftosaurWorkout w : workouts) {
                assertNotNull(w.duration(), "duration of " + w.startedAt());
                assertTrue(w.endedAt().isAfter(w.startedAt()), "end of " + w.startedAt());
            }
        }

        @Test
        void everyExerciseHasANameAndAtLeastOneSet() {
            for (LiftosaurWorkout w : workouts) {
                for (LiftosaurExercise e : w.exercises()) {
                    assertFalse(e.name().isBlank(), "name in " + w.startedAt());
                    assertFalse(e.sets().isEmpty(), e.name() + " in " + w.startedAt());
                }
            }
        }

        @Test
        void everyWeightIsNonNegativePoundsWithTwoDecimals() {
            workouts.stream()
                    .flatMap(w -> w.exercises().stream())
                    .flatMap(e -> java.util.stream.Stream.concat(e.sets().stream(), e.warmups().stream()))
                    .forEach(set -> {
                        assertNotNull(set.weightLb());
                        assertTrue(set.weightLb().signum() >= 0, "negative weight " + set);
                        assertEquals(2, set.weightLb().scale(), "scale of " + set.weightLb());
                    });
        }

        @Test
        void noRecordUsesHoldsRpeOrAmrapInPerformedSets() {
            // Documents the current history; if this fails, new notation showed up in real data.
            workouts.stream()
                    .flatMap(w -> w.exercises().stream())
                    .flatMap(e -> e.sets().stream())
                    .forEach(set -> assertAll(
                            () -> assertNull(set.durationS()),
                            () -> assertNull(set.rpe()),
                            () -> assertFalse(set.amrap())));
        }

        @Test
        void newestRecordInDetail() {
            LiftosaurWorkout w = parser.parse(CapturedHistory.text(0));

            assertAll(
                    () -> assertEquals(Instant.parse("2026-12-11T12:08:19Z"), w.startedAt()),
                    () -> assertEquals(Duration.ofSeconds(2606), w.duration()),
                    () -> assertEquals(Instant.parse("2026-12-11T12:51:45Z"), w.endedAt()),
                    () -> assertEquals("4-Week Volleyball Tournament Prep", w.program()),
                    () -> assertEquals("Week 4 - Lower Power", w.dayName()),
                    () -> assertEquals(4, w.week()),
                    () -> assertEquals(1, w.dayInWeek()),
                    () -> assertNull(w.note()),
                    () -> assertEquals(
                            List.of("Jump Squat", "Squat", "Standing Calf Raise, Leverage Machine",
                                    "Pallof Press", "Crunch, Leverage Machine"),
                            w.exercises().stream().map(LiftosaurExercise::name).toList()));

            LiftosaurExercise jumpSquat = w.exercises().getFirst();
            assertAll(
                    () -> assertEquals(List.of(lb("65.00"), lb("55.00")),
                            jumpSquat.sets().stream().map(LiftosaurSet::weightLb).toList()),
                    () -> assertEquals(List.of(4, 4), jumpSquat.sets().stream().map(LiftosaurSet::reps).toList()),
                    () -> assertEquals(1, jumpSquat.warmups().size()),
                    () -> assertEquals(lb("45.00"), jumpSquat.warmups().getFirst().weightLb()),
                    () -> assertEquals("2x4 55lb 120s", jumpSquat.target()));
        }

        @Test
        void unilateralBicepCurl() {
            LiftosaurExercise curl = parser.parse(CapturedHistory.text(1)).exercises().getLast();

            assertEquals("Bicep Curl", curl.name());
            assertEquals(3, curl.sets().size());
            for (LiftosaurSet set : curl.sets()) {
                assertEquals(12, set.reps());
                assertEquals(12, set.repsLeft());
                assertEquals(lb("27.50"), set.weightLb());
            }
        }

        @Test
        void unilateralWarmups() {
            // Dec 4: "Bulgarian Split Squat / 3x9|9 30lb / warmup: 1x5|5 15lb"
            LiftosaurExercise split = parser.parse(CapturedHistory.text(4)).exercises().get(2);

            assertEquals("Bulgarian Split Squat", split.name());
            LiftosaurSet warmup = split.warmups().getFirst();
            assertEquals(5, warmup.reps());
            assertEquals(5, warmup.repsLeft());
            assertEquals(lb("15.00"), warmup.weightLb());
        }

        @Test
        void exerciseNotesFromTheHistory() {
            List<LiftosaurExercise> exercises = parser.parse(CapturedHistory.text(2)).exercises();

            assertEquals("Full approach", exercises.getFirst().note());
            assertNull(exercises.get(1).note());
            assertEquals("Stricter form", exercises.getLast().note());
        }

        @Test
        void adHocWorkoutWithoutAProgram() {
            // Nov 7: "2026-11-07 19:10:05 +00:00 / duration: 2307s / exercises: {"
            LiftosaurWorkout w = parser.parse(CapturedHistory.text(16));

            assertAll(
                    () -> assertNull(w.program()),
                    () -> assertNull(w.dayName()),
                    () -> assertNull(w.week()),
                    () -> assertNull(w.dayInWeek()),
                    () -> assertEquals(Duration.ofSeconds(2307), w.duration()),
                    () -> assertEquals(8, w.exercises().size()),
                    () -> assertEquals("Laying on half bosu ball", w.exercises().get(2).note()),
                    () -> assertNull(w.exercises().get(1).target(), "no target written"));
        }

        @Test
        void programNameWithASlash() {
            LiftosaurWorkout w = parser.parse(CapturedHistory.text(12));

            assertEquals("6-Week Upper/Lower – Strength + Hypertrophy", w.program());
            assertEquals("Week 1 - Lower A – Strength", w.dayName());
        }

        @Test
        void targetsWithRangesAndNoWeightAreKeptAsText() {
            // Sep 29: "Standing Calf Raise, Leverage Machine / 4x11 120lb / target: 4x10-15 60s"
            LiftosaurExercise calves = parser.parse(CapturedHistory.text(34)).exercises().get(4);

            assertEquals("Standing Calf Raise, Leverage Machine", calves.name());
            assertEquals("4x10-15 60s", calves.target());
            assertEquals(4, calves.sets().size());
        }
    }

    // =====================================================================================
    // Header
    // =====================================================================================

    @Nested
    class Header {

        @ParameterizedTest
        @CsvSource({
                "2026-12-11 12:08:19 +00:00, 2026-12-11T12:08:19Z",   // live API format
                "2026-12-11 07:08:19 -05:00, 2026-12-11T12:08:19Z",   // live format with an offset
                "2026-03-01T10:00:00Z,       2026-03-01T10:00:00Z",   // documented ISO format
                "2026-03-01T05:00:00-05:00,  2026-03-01T10:00:00Z"    // ISO with an offset
        })
        void acceptsBothTimestampFormats(String header, String expected) {
            LiftosaurWorkout w = parser.parse(header + " / exercises: {\n}");
            assertEquals(Instant.parse(expected), w.startedAt());
        }

        @Test
        void readsEveryKnownField() {
            LiftosaurWorkout w = parser.parse("""
                    2026-03-01T10:00:00Z / program: "5/3/1" / dayName: "Push Day" / week: 2 / dayInWeek: 5 / duration: 1235s / exercises: {
                    }
                    """);

            assertAll(
                    () -> assertEquals("5/3/1", w.program()),
                    () -> assertEquals("Push Day", w.dayName()),
                    () -> assertEquals(2, w.week()),
                    () -> assertEquals(5, w.dayInWeek()),
                    () -> assertEquals(Duration.ofSeconds(1235), w.duration()),
                    () -> assertEquals(Instant.parse("2026-03-01T10:20:35Z"), w.endedAt()),
                    () -> assertTrue(w.exercises().isEmpty()));
        }

        @Test
        void onlyTheTimestampIsRequired() {
            LiftosaurWorkout w = parser.parse("2026-03-01T10:00:00Z / exercises: {\n}");

            assertAll(
                    () -> assertNull(w.program()),
                    () -> assertNull(w.dayName()),
                    () -> assertNull(w.week()),
                    () -> assertNull(w.dayInWeek()),
                    () -> assertNull(w.duration()),
                    () -> assertNull(w.endedAt()),
                    () -> assertNull(w.note()));
        }

        @Test
        void dayIsAnAliasForDayInWeek() {
            assertEquals(3, parser.parse("2026-03-01T10:00:00Z / day: 3 / exercises: {\n}").dayInWeek());
        }

        @Test
        void unknownFieldsAreIgnored() {
            LiftosaurWorkout w = parser.parse(
                    "2026-03-01T10:00:00Z / mood: \"great\" / gym: 2 / week: 1 / exercises: {\n}");
            assertEquals(1, w.week());
        }

        @Test
        void separatorInsideQuotesIsPartOfTheName() {
            LiftosaurWorkout w = parser.parse(
                    "2026-03-01T10:00:00Z / program: \"Push / Pull / Legs\" / dayName: \"Pull\" / exercises: {\n}");

            assertEquals("Push / Pull / Legs", w.program());
            assertEquals("Pull", w.dayName());
        }

        @Test
        void escapedQuotesInNames() {
            LiftosaurWorkout w = parser.parse(
                    "2026-03-01T10:00:00Z / program: \"The \\\"Big\\\" Program\" / exercises: {\n}");
            assertEquals("The \"Big\" Program", w.program());
        }

        @Test
        void windowsLineEndings() {
            LiftosaurWorkout w = parser.parse(
                    "2026-03-01T10:00:00Z / exercises: {\r\n  Squat / 3x5 185lb\r\n}\r\n");

            assertEquals(3, w.exercises().getFirst().sets().size());
        }

        @Test
        void blankLinesAndIndentationAreIgnored() {
            LiftosaurWorkout w = parser.parse(
                    "\n\n2026-03-01T10:00:00Z / exercises: {\n\n      Squat / 1x5 185lb\n\n   }\n\n");

            assertEquals("Squat", w.exercises().getFirst().name());
        }
    }

    // =====================================================================================
    // Notes
    // =====================================================================================

    @Nested
    class Notes {

        @Test
        void linesBeforeTheHeaderAreTheWorkoutNote() {
            LiftosaurWorkout w = parser.parse("""
                    // Felt strong
                    // Slept 8 hours
                    2026-03-01T10:00:00Z / exercises: {
                      Squat / 1x5 185lb
                    }
                    """);

            assertEquals("Felt strong\nSlept 8 hours", w.note());
            assertNull(w.exercises().getFirst().note());
        }

        @Test
        void aNoteBelongsToTheNextExerciseOnly() {
            List<LiftosaurExercise> exercises = parser.parse(workout(
                    "Squat / 1x5 185lb",
                    "// Paused reps",
                    "Bench Press / 1x5 135lb",
                    "Row / 1x5 95lb")).exercises();

            assertNull(exercises.get(0).note());
            assertEquals("Paused reps", exercises.get(1).note());
            assertNull(exercises.get(2).note());
        }

        @Test
        void consecutiveNotesAreJoined() {
            LiftosaurExercise squat = parser.parse(workout(
                    "// Belt on last set",
                    "//   Knees caved a bit  ",
                    "Squat / 1x5 185lb")).exercises().getFirst();

            assertEquals("Belt on last set\nKnees caved a bit", squat.note());
        }
    }

    // =====================================================================================
    // Exercise lines and sections
    // =====================================================================================

    @Nested
    class ExerciseLines {

        @Test
        void nameKeepsTheEquipmentAndCase() {
            List<String> names = parser.parse(workout(
                    "Squat, Barbell / 1x5 185lb",
                    "Chest press / 1x10 60lb",
                    "Goblet Squat, Kettlebell / 1x10 20lb")).exercises().stream()
                    .map(LiftosaurExercise::name).toList();

            assertEquals(List.of("Squat, Barbell", "Chest press", "Goblet Squat, Kettlebell"), names);
        }

        @Test
        void performedSetsOnly() {
            LiftosaurExercise e = parser.parse(workout("Sit Up / 2x20 0lb")).exercises().getFirst();

            assertEquals(2, e.sets().size());
            assertTrue(e.warmups().isEmpty());
            assertNull(e.target());
        }

        @Test
        void allThreeSections() {
            LiftosaurExercise e = parser.parse(workout(
                    "Deadlift / 3x2 250lb / warmup: 1x3 125lb, 1x2 185lb / target: 3x2 250lb 210s")).exercises().getFirst();

            assertAll(
                    () -> assertEquals(3, e.sets().size()),
                    () -> assertEquals(List.of(lb("125.00"), lb("185.00")),
                            e.warmups().stream().map(LiftosaurSet::weightLb).toList()),
                    () -> assertEquals(List.of(3, 2), e.warmups().stream().map(LiftosaurSet::reps).toList()),
                    () -> assertEquals("3x2 250lb 210s", e.target()));
        }

        @Test
        void sectionsAfterThePerformedSetsCanComeInEitherOrder() {
            LiftosaurExercise e = parser.parse(workout(
                    "Squat / 1x5 185lb / target: 1x5 185lb 180s / warmup: 1x5 95lb")).exercises().getFirst();

            assertEquals(1, e.sets().size());
            assertEquals(1, e.warmups().size());
            assertEquals("1x5 185lb 180s", e.target());
        }

        @Test
        void exerciseWithNoPerformedSets() {
            // A skipped exercise: only the prescription (and maybe warmups) was written.
            LiftosaurExercise e = parser.parse(workout(
                    "Squat / warmup: 1x5 95lb / target: 3x5 185lb 180s")).exercises().getFirst();

            assertTrue(e.sets().isEmpty());
            assertEquals(1, e.warmups().size());
            assertEquals("3x5 185lb 180s", e.target());
        }

        @Test
        void targetIsNotValidated() {
            LiftosaurExercise e = parser.parse(workout(
                    "Lying Leg Curl / 1x10 90lb / target: 2x12-12 80lb 90s, 1x1-12 90s")).exercises().getFirst();

            assertEquals("2x12-12 80lb 90s, 1x1-12 90s", e.target());
        }

        @Test
        void workoutWithNoExercises() {
            assertTrue(parser.parse("2026-03-01T10:00:00Z / exercises: {\n}").exercises().isEmpty());
        }

        @Test
        void exercisesKeepTheirOrder() {
            List<String> names = parser.parse(workout(
                    "C / 1x1 1lb", "A / 1x1 1lb", "B / 1x1 1lb")).exercises().stream()
                    .map(LiftosaurExercise::name).toList();

            assertEquals(List.of("C", "A", "B"), names);
        }
    }

    // =====================================================================================
    // Set notation
    // =====================================================================================

    @Nested
    class SetNotation {

        @Test
        void groupsExpandIntoIndividualSetsInOrder() {
            List<LiftosaurSet> sets = sets("Face Pull / 1x12 45lb, 2x12 44lb, 1x10 40lb");

            assertEquals(List.of(lb("45.00"), lb("44.00"), lb("44.00"), lb("40.00")),
                    sets.stream().map(LiftosaurSet::weightLb).toList());
            assertEquals(List.of(12, 12, 12, 10), sets.stream().map(LiftosaurSet::reps).toList());
        }

        @Test
        void aPlainSet() {
            LiftosaurSet set = onlySet("Squat / 1x5 185lb");

            assertAll(
                    () -> assertEquals(5, set.reps()),
                    () -> assertEquals(lb("185.00"), set.weightLb()),
                    () -> assertNull(set.repsLeft()),
                    () -> assertNull(set.durationS()),
                    () -> assertNull(set.durationLeftS()),
                    () -> assertNull(set.rpe()),
                    () -> assertFalse(set.amrap()));
        }

        @ParameterizedTest
        @CsvSource({
                "185lb,   185.00",
                "27.5lb,  27.50",
                "107.5lb, 107.50",
                "12.5lb,  12.50",
                "0lb,     0.00",
                "550lb,   550.00",
                "1.25lb,  1.25"
        })
        void poundsAreKeptExactly(String weight, String expected) {
            assertEquals(lb(expected), onlySet("Lift / 1x5 " + weight).weightLb());
        }

        @ParameterizedTest
        @CsvSource({
                "100kg, 220.46",
                "20kg,  44.09",
                "2.5kg, 5.51",
                "0kg,   0.00",
                "60kg,  132.28"
        })
        void kilogramsAreConvertedToPounds(String weight, String expected) {
            assertEquals(lb(expected), onlySet("Lift / 1x5 " + weight).weightLb());
        }

        @Test
        void unilateralReps() {
            LiftosaurSet set = onlySet("Bent Over One Arm Row / 1x8|7 55lb");

            assertEquals(8, set.reps());
            assertEquals(7, set.repsLeft());
        }

        @Test
        void amrap() {
            LiftosaurSet set = onlySet("Deadlift / 1x5+ 275lb");

            assertTrue(set.amrap());
            assertEquals(5, set.reps());
        }

        @ParameterizedTest
        @CsvSource({
                "@7,   7",
                "@8.5, 8.5",
                "@8+,  8",
                "@10,  10"
        })
        void rpe(String token, String expected) {
            assertEquals(new BigDecimal(expected), onlySet("Bench / 1x5 185lb " + token).rpe());
        }

        @Test
        void rpePerGroup() {
            List<LiftosaurSet> sets = sets("Bench Press, Barbell / 3x8 185lb @7, 1x6 185lb @9");

            assertEquals(List.of(new BigDecimal("7"), new BigDecimal("7"), new BigDecimal("7"), new BigDecimal("9")),
                    sets.stream().map(LiftosaurSet::rpe).toList());
        }

        @Test
        void hold() {
            List<LiftosaurSet> sets = sets("Wall Sit / 2x1 0kg 60s, 1x1 0kg 52s");

            assertEquals(List.of(60, 60, 52), sets.stream().map(LiftosaurSet::durationS).toList());
            assertNull(sets.getFirst().durationLeftS());
        }

        @Test
        void unilateralHoldWithoutWeight() {
            LiftosaurSet set = onlySet("Side Plank / 1x1|1 40s|35s");

            assertAll(
                    () -> assertEquals(1, set.reps()),
                    () -> assertEquals(1, set.repsLeft()),
                    () -> assertEquals(40, set.durationS()),
                    () -> assertEquals(35, set.durationLeftS()),
                    () -> assertNull(set.weightLb()));
        }

        @Test
        void unrecordedSideOfAHoldIsNull() {
            LiftosaurSet set = onlySet("Side Plank / 1x1|1 ?|35s");

            assertNull(set.durationS());
            assertEquals(35, set.durationLeftS());
        }

        @Test
        void tokensAfterSetsAndRepsCanComeInAnyOrder() {
            LiftosaurSet a = onlySet("Bench / 1x5 185lb @8 30s");
            LiftosaurSet b = onlySet("Bench / 1x5 @8 30s 185lb");

            assertEquals(a, b);
        }

        @Test
        void extraWhitespaceBetweenTokensAndGroups() {
            List<LiftosaurSet> sets = sets("Squat /  2x5   185lb ,  1x3  205lb  ");

            assertEquals(List.of(lb("185.00"), lb("185.00"), lb("205.00")),
                    sets.stream().map(LiftosaurSet::weightLb).toList());
        }

        @Test
        void largeGroupsExpandFully() {
            assertEquals(10, sets("Push Up / 10x10 0lb").size());
        }
    }

    // =====================================================================================
    // Rejected input
    // =====================================================================================

    @Nested
    class Rejects {

        @ParameterizedTest
        @ValueSource(strings = {
                "Squat / 3x5 185lbs",          // unknown unit
                "Squat / 3x5 185",             // weight without a unit
                "Squat / 3x8-12 185lb",        // range in performed sets
                "Squat / 3 x 5 185lb",         // spaced count
                "Squat / x5 185lb",            // missing count
                "Squat / 3x5 185lb 205lb",     // two weights
                "Squat / 3x5 185lb @7 @8",     // two RPEs
                "Squat / 3x5 185lb 30s 40s",   // two holds
                "Squat / 3x5 185lb, ",         // trailing empty group
                "Squat / 3x5 185lb / notes: x",// unknown section
                "Squat / 3x5 185lb / 1x5 95lb" // unprefixed section after the first
        })
        void badExerciseLines(String line) {
            assertThrows(LiftosaurHistoryParseException.class, () -> parser.parse(workout(line)));
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "yesterday / exercises: {\n}",                                         // bad timestamp
                "2026-03-01 / exercises: {\n}",                                        // date only
                "2026-03-01T10:00:00Z / duration: 20m / exercises: {\n}",              // duration not in seconds
                "2026-03-01T10:00:00Z / week: two / exercises: {\n}",                  // non-numeric week
                "2026-03-01T10:00:00Z / program: 5x5 / exercises: {\n}",               // unquoted name
                "2026-03-01T10:00:00Z / program: \"open / exercises: {\n}",            // unterminated quote
                "2026-03-01T10:00:00Z / just words / exercises: {\n}",                 // field without a key
                "2026-03-01T10:00:00Z / duration: 60s\n  Squat / 1x5 185lb\n}"         // header without "exercises: {"
        })
        void badHeaders(String text) {
            assertThrows(LiftosaurHistoryParseException.class, () -> parser.parse(text));
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "",
                "   ",
                "\n\n",
                "// only a note",
                "2026-03-01T10:00:00Z / exercises: {\n  Squat / 1x5 185lb",            // no closing brace
                "2026-03-01T10:00:00Z / exercises: {\n}\n2026-03-02T10:00:00Z / exercises: {\n}"  // two workouts
        })
        void badStructure(String text) {
            assertThrows(LiftosaurHistoryParseException.class, () -> parser.parse(text));
        }

        @Test
        void nullText() {
            assertThrows(LiftosaurHistoryParseException.class, () -> parser.parse(null));
        }

        @Test
        void messageNamesTheTokenAndTheLine() {
            LiftosaurHistoryParseException e = assertThrows(LiftosaurHistoryParseException.class,
                    () -> parser.parse(workout("Squat / 3x5 185lbs")));

            assertTrue(e.getMessage().contains("'185lbs'"), e.getMessage());
            assertTrue(e.getMessage().contains("Squat / 3x5 185lbs"), e.getMessage());
        }

        @Test
        void messageIsOneLineAndShortForHugeInput() {
            String longName = "X".repeat(500);
            LiftosaurHistoryParseException e = assertThrows(LiftosaurHistoryParseException.class,
                    () -> parser.parse(workout(longName + " / 3x5 185lbs")));

            assertFalse(e.getMessage().contains("\n"));
            assertTrue(e.getMessage().length() < 300, "length " + e.getMessage().length());
        }
    }
}
