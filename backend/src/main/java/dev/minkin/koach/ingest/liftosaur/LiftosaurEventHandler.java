package dev.minkin.koach.ingest.liftosaur;

import dev.minkin.koach.activity.ExerciseSet;
import dev.minkin.koach.activity.WorkoutWriter;
import dev.minkin.koach.configuration.KoachProperties;
import dev.minkin.koach.ingest.*;
import dev.minkin.koach.activity.WorkoutRecord;
import dev.minkin.koach.ingest.liftosaur.types.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Component
@Slf4j
class LiftosaurEventHandler implements RawEventHandler {

    private static final String SOURCE = DeviceSource.LIFTOSAUR.getValue();

    private final ObjectMapper objectMapper;
    private final WorkoutWriter workouts;
    private final ZoneId zone;
    private final LiftosaurHistoryParser parser = new LiftosaurHistoryParser();

    LiftosaurEventHandler(ObjectMapper objectMapper, WorkoutWriter workouts, KoachProperties props) {
        this.objectMapper = objectMapper;
        this.workouts = workouts;
        this.zone = ZoneId.of(props.timezone());
    }

    @Override
    public ExternalSource source() {
        return ExternalSource.LIFTOSAUR;
    }

    @Override
    public void handle(RawEvent event) {
        if (event.kind() != Kind.HISTORY) {
            throw new IllegalStateException("Unexpected Liftosaur kind: " + event.kind());
        }
        LiftosaurWindow window = objectMapper.readValue(event.payload(), LiftosaurWindow.class);

        Set<String> seen = new HashSet<>();
        for (HistoryRecord record : window.records()) {
            LiftosaurWorkout parsed = parser.parse(record.text());
            String externalId = String.valueOf(record.id());
            workouts.upsertWithSets(toWorkout(externalId, parsed), toSets(parsed));
            seen.add(externalId);
        }

        if (window.windowStart() != null) {
            deleteMissing(window.windowStart(), seen);
        }
        log.info("Liftosaur event {}: {} workout(s)", event.id(), seen.size());
    }

    private WorkoutRecord toWorkout(String externalId, LiftosaurWorkout w) {
        return new WorkoutRecord(SOURCE, externalId, w.startedAt(), w.endedAt(), "strength",
                w.program(), w.dayName(), null, null, null);
    }

    /** Warmups first, then working sets, per exercise; one running index across the workout. */
    private static List<ExerciseSet> toSets(LiftosaurWorkout w) {
        List<ExerciseSet> sets = new ArrayList<>();
        int index = 0;
        for (LiftosaurExercise e : w.exercises()) {
            for (LiftosaurSet s : e.warmups()) sets.add(toSet(index++, e.name(), s, true));
            for (LiftosaurSet s : e.sets())    sets.add(toSet(index++, e.name(), s, false));
        }
        return sets;
    }

    private static ExerciseSet toSet(int index, String exercise, LiftosaurSet s, boolean warmup) {
        return new ExerciseSet(index, exercise, s.weightLb(), s.reps(), s.repsLeft(), s.durationS(), s.rpe(), warmup);
    }

    private void deleteMissing(LocalDate windowStart, Set<String> seen) {
        Instant cutoff = windowStart.plusDays(1).atStartOfDay(zone).toInstant();   // 1-day safety margin
        if (seen.isEmpty()) {
            long existing = workouts.count(SOURCE, cutoff);
            if (existing > 0) {
                log.warn("Liftosaur window since {} came back empty but {} workout(s) are stored; not deleting",
                        windowStart, existing);
            }
            return;
        }
        int deleted = workouts.deleteMissing(SOURCE, cutoff, seen);
        if (deleted > 0) {
            log.info("Deleted {} Liftosaur workout(s) removed in the app since {}", deleted, windowStart);
        }
    }
}