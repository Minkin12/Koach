package dev.minkin.koach.ingest.liftosaur.types;

import java.math.BigDecimal;

/**
 * One performed set.
 *
 * @param reps          reps, or right-side reps for unilateral sets ("8|7" → 8)
 * @param repsLeft      left-side reps for unilateral sets, else null
 * @param weightLb      pounds, 2 decimals (kg input converted); null for timed sets written without a weight
 * @param durationS     hold time in seconds (right side for unilateral), null if not a timed set or "?"
 * @param durationLeftS left-side hold time for unilateral timed sets
 * @param rpe           logged RPE, null if none
 * @param amrap         reps written with a trailing "+"
 */
public record LiftosaurSet(
        int reps,
        Integer repsLeft,
        BigDecimal weightLb,
        Integer durationS,
        Integer durationLeftS,
        BigDecimal rpe,
        boolean amrap) {
}
