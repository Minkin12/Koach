package dev.minkin.koach.ingest.hae.types;

import java.time.Instant;

public record WorkoutRecord(
        String source,
        String externalId,
        Instant startedAt,
        Instant endedAt,
        String type,
        String program,
        String dayName,
        Double effortScore,
        Double energyKcal,
        Double avgHrBpm
) {}