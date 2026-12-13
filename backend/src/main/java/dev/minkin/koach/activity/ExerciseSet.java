package dev.minkin.koach.activity;

import java.math.BigDecimal;

public record ExerciseSet(
        int setIndex,
        String exercise,
        BigDecimal weightLb,
        int reps,
        Integer repsLeft,
        Integer durationS,
        BigDecimal rpe,
        boolean warmup) {}
