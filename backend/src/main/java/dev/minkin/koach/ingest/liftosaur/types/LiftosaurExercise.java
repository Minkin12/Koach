package dev.minkin.koach.ingest.liftosaur.types;

import java.util.List;

/**
 * One exercise line. {@code warmups} and {@code sets} are expanded, in order ("3x5 185lb" becomes three entries).
 * {@code target} is the prescription kept as raw text (e.g. "3x8-12 185lb @8 90s"); it isn't stored yet.
 */
public record LiftosaurExercise(
        String name,
        String note,
        List<LiftosaurSet> warmups,
        List<LiftosaurSet> sets,
        String target) {
}
