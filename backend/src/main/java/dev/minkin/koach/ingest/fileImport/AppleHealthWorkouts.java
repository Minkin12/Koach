package dev.minkin.koach.ingest.fileImport;

import dev.minkin.koach.activity.WorkoutRecord;
import dev.minkin.koach.ingest.fileImport.AppleHealthReader.EffortRating;
import dev.minkin.koach.ingest.fileImport.AppleHealthReader.ExportedWorkout;

import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Exported workouts → WorkoutRecords named and shaped like the ones HAE delivers. */
final class AppleHealthWorkouts {

    private static final String PREFIX = "HKWorkoutActivityType";
    /** Activities HAE names "Indoor …" / "Outdoor …". */
    private static final Set<String> INDOOR_OUTDOOR = Set.of("Walking", "Running", "Cycling");
    /** An effort rating counts for a workout if it starts within the workout (with a minute of slack). */
    private static final Duration SLACK = Duration.ofMinutes(1);

    private AppleHealthWorkouts() {}

    static WorkoutRecord toRecord(ExportedWorkout w, List<EffortRating> efforts) {
        String activity = w.activityType() == null ? "Other" : w.activityType().replace(PREFIX, "");
        return new WorkoutRecord(
                w.source(),
                // Export files carry no workout UUID; start + type identifies a workout for re-imports.
                "ah:" + w.start().getEpochSecond() + ":" + activity,
                w.start(),
                w.end(),
                name(activity, w.indoor()),
                null,
                null,
                effort(w, efforts).orElse(null),
                w.energyKcal(),
                w.avgHrBpm());
    }

    /** "TraditionalStrengthTraining" → "Traditional Strength Training"; Walking + outdoor → "Outdoor Walk". */
    static String name(String activity, Boolean indoor) {
        if (INDOOR_OUTDOOR.contains(activity) && indoor != null) {
            String verb = switch (activity) {
                case "Walking" -> "Walk";
                case "Running" -> "Run";
                default -> "Cycle";
            };
            return (indoor ? "Indoor " : "Outdoor ") + verb;
        }
        return activity.replaceAll("(?<=[a-z])(?=[A-Z])", " ");
    }

    /** The user's own rating inside the workout, else Apple's estimate, else none. */
    private static Optional<Double> effort(ExportedWorkout w, List<EffortRating> efforts) {
        return efforts.stream()
                .filter(e -> !e.start().isBefore(w.start().minus(SLACK)) && !e.start().isAfter(w.end().plus(SLACK)))
                .min(Comparator.comparing(EffortRating::estimated)           // false (user's own) sorts first
                        .thenComparing(e -> Duration.between(w.start(), e.start()).abs()))  // back-to-back workouts
                .map(EffortRating::value);
    }
}
