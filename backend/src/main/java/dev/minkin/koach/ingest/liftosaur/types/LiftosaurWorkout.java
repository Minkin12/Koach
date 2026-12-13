package dev.minkin.koach.ingest.liftosaur.types;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * One parsed Liftohistory record. Optional header fields are null when Liftosaur leaves them out
 * (ad-hoc workouts have no program, day name, week or day).
 */
public record LiftosaurWorkout(
        Instant startedAt,
        Duration duration,
        String program,
        String dayName,
        Integer week,
        Integer dayInWeek,
        String note,
        List<LiftosaurExercise> exercises) {

    public Instant endedAt() {
        return duration == null ? null : startedAt.plus(duration);
    }
}
