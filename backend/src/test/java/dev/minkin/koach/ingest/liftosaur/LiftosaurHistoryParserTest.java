package dev.minkin.koach.ingest.liftosaur;

import dev.minkin.koach.ingest.liftosaur.types.LiftosaurExercise;
import dev.minkin.koach.ingest.liftosaur.types.LiftosaurSet;
import dev.minkin.koach.ingest.liftosaur.types.LiftosaurWorkout;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LiftosaurHistoryParserTest {

    private final LiftosaurHistoryParser parser = new LiftosaurHistoryParser();

    // ---------- real history (src/test/resources/liftosaur/history.json) ----------

    @Test
    void parsesEveryCapturedRecord() throws IOException {
        List<LiftosaurWorkout> workouts = capturedTexts().stream().map(parser::parse).toList();

        assertThat(workouts).hasSize(40);
        assertThat(workouts).flatExtracting(LiftosaurWorkout::exercises).hasSize(216);
        assertThat(workouts).flatExtracting(LiftosaurWorkout::exercises)
                .flatExtracting(LiftosaurExercise::sets).hasSize(628);
        assertThat(workouts).flatExtracting(LiftosaurWorkout::exercises)
                .flatExtracting(LiftosaurExercise::warmups).hasSize(227);
    }

    @Test
    void parsesTheHeader() {
        LiftosaurWorkout w = parser.parse(captured(0));

        assertThat(w.startedAt()).isEqualTo(Instant.parse("2026-12-11T12:08:19Z"));
        assertThat(w.duration()).isEqualTo(Duration.ofSeconds(2606));
        assertThat(w.endedAt()).isEqualTo(Instant.parse("2026-12-11T12:51:45Z"));
        assertThat(w.program()).isEqualTo("4-Week Volleyball Tournament Prep");
        assertThat(w.dayName()).isEqualTo("Week 4 - Lower Power");
        assertThat(w.week()).isEqualTo(4);
        assertThat(w.dayInWeek()).isEqualTo(1);
        assertThat(w.note()).isNull();
    }

    @Test
    void expandsSetGroupsInOrderAndConvertsPoundsToKilograms() {
        LiftosaurExercise jumpSquat = parser.parse(captured(0)).exercises().getFirst();

        assertThat(jumpSquat.name()).isEqualTo("Jump Squat");
        assertThat(jumpSquat.sets()).extracting(LiftosaurSet::weightKg)
                .containsExactly(kg("29.484"), kg("24.948"));        // 65 lb, 55 lb
        assertThat(jumpSquat.warmups()).singleElement()
                .extracting(LiftosaurSet::reps, LiftosaurSet::weightKg)
                .containsExactly(4, kg("20.412"));                   // 45 lb
        assertThat(jumpSquat.target()).isEqualTo("2x4 55lb 120s");
    }

    @Test
    void keepsTheEquipmentInTheExerciseName() {
        assertThat(parser.parse(captured(0)).exercises())
                .extracting(LiftosaurExercise::name)
                .contains("Standing Calf Raise, Leverage Machine", "Squat");
    }

    @Test
    void parsesUnilateralReps() {
        LiftosaurExercise curl = parser.parse(captured(1)).exercises().get(6);

        assertThat(curl.name()).isEqualTo("Bicep Curl");
        assertThat(curl.sets()).hasSize(3).allSatisfy(set -> {
            assertThat(set.reps()).isEqualTo(12);
            assertThat(set.repsLeft()).isEqualTo(12);
            assertThat(set.weightKg()).isEqualTo(kg("12.474"));     // 27.5 lb
        });
    }

    @Test
    void attachesCommentsToTheFollowingExercise() {
        List<LiftosaurExercise> exercises = parser.parse(captured(2)).exercises();

        assertThat(exercises.getFirst().note()).isEqualTo("Full approach");
        assertThat(exercises.get(1).note()).isNull();
        assertThat(exercises.getLast().note()).isEqualTo("Stricter form");
    }

    @Test
    void workoutsWithoutAProgramHaveNullProgramFields() {
        LiftosaurWorkout adHoc = parser.parse(captured(16));

        assertThat(adHoc.program()).isNull();
        assertThat(adHoc.dayName()).isNull();
        assertThat(adHoc.week()).isNull();
        assertThat(adHoc.exercises()).hasSize(8);
    }

    @Test
    void bodyweightSetsHaveZeroWeight() {
        LiftosaurExercise dragonFlag = parser.parse(captured(2)).exercises().getLast();

        assertThat(dragonFlag.sets()).extracting(LiftosaurSet::weightKg).containsOnly(kg("0.000"));
    }

    // ---------- notation from the format reference not in the captured history yet ----------

    @Test
    void parsesRpeAmrapKilogramsAndHolds() {
        LiftosaurWorkout w = parser.parse("""
                // Felt strong
                2026-03-01T10:00:00Z / program: "A / B" / dayName: "Push" / week: 1 / day: 5 / mood: "great" / exercises: {
                  Bench Press, Barbell / 3x8 185lb @7, 1x6 185lb @8+ / warmup: 1x10 95lb / target: 3x8-12 185lb @8 90s
                  OHP / 1x5+ 100kg
                  Wall Sit / 2x1 0kg 60s, 1x1 0kg 52s / target: 3x1 0kg 60s|45s
                  Side Plank / 1x1|1 40s|35s, 1x1|1 ?|35s
                }
                """);

        assertThat(w.startedAt()).isEqualTo(Instant.parse("2026-03-01T10:00:00Z"));   // ISO timestamps too
        assertThat(w.program()).isEqualTo("A / B");                                     // " / " inside quotes
        assertThat(w.dayInWeek()).isEqualTo(5);                                         // "day:" alias
        assertThat(w.note()).isEqualTo("Felt strong");
        assertThat(w.duration()).isNull();

        LiftosaurExercise bench = w.exercises().get(0);
        assertThat(bench.sets()).extracting(LiftosaurSet::rpe)
                .containsExactly(new BigDecimal("7"), new BigDecimal("7"), new BigDecimal("7"), new BigDecimal("8"));

        LiftosaurSet ohp = w.exercises().get(1).sets().getFirst();
        assertThat(ohp.amrap()).isTrue();
        assertThat(ohp.weightKg()).isEqualTo(kg("100.000"));

        assertThat(w.exercises().get(2).sets()).extracting(LiftosaurSet::durationS).containsExactly(60, 60, 52);

        List<LiftosaurSet> plank = w.exercises().get(3).sets();
        assertThat(plank.get(0)).extracting(LiftosaurSet::durationS, LiftosaurSet::durationLeftS, LiftosaurSet::weightKg)
                .containsExactly(40, 35, null);
        assertThat(plank.get(1).durationS()).isNull();                                  // "?" = not recorded
        assertThat(plank.get(1).durationLeftS()).isEqualTo(35);
    }

    // ---------- failures ----------

    @ParameterizedTest
    @ValueSource(strings = {
            "2026-03-01T10:00:00Z / exercises: {\n  Squat / 3x5 185lbs\n}",           // unknown unit
            "2026-03-01T10:00:00Z / exercises: {\n  Squat / 3x8-12 185lb\n}",         // range in performed sets
            "2026-03-01T10:00:00Z / exercises: {\n  Squat / 3x5 185lb / notes: x\n}", // unknown section
            "2026-03-01T10:00:00Z / exercises: {\n  Squat / 3x5 185lb\n",             // no closing brace
            "2026-03-01T10:00:00Z / exercises: {\n}\nextra",                          // text after the workout
            "yesterday / exercises: {\n}",                                            // bad timestamp
            "2026-03-01T10:00:00Z / duration: 20m / exercises: {\n}",                 // duration not in seconds
            "2026-03-01T10:00:00Z / program: \"open / exercises: {\n}",               // unterminated quote
            "   "
    })
    void rejectsTextItDoesNotUnderstand(String text) {
        assertThatThrownBy(() -> parser.parse(text)).isInstanceOf(LiftosaurHistoryParseException.class);
    }

    // ---------- helpers ----------

    private static BigDecimal kg(String value) {
        return new BigDecimal(value);
    }

    private static String captured(int index) {
        try {
            return capturedTexts().get(index);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<String> capturedTexts() throws IOException {
        String json = new ClassPathResource("liftosaur/history.json").getContentAsString(StandardCharsets.UTF_8);
        List<String> texts = new ArrayList<>();
        for (JsonNode record : JsonMapper.builder().build().readTree(json).path("data").path("records")) {
            texts.add(record.path("text").asString());
        }
        return texts;
    }
}
