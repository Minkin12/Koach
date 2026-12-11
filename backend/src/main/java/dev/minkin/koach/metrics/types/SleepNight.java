package dev.minkin.koach.metrics.types;

import dev.minkin.koach.ingest.DeviceSource;

import java.time.Instant;
import java.time.LocalDate;

public record SleepNight(LocalDate night,
                         DeviceSource source,
                         Instant sleepStart,
                         Instant sleepEnd,
                         Instant inBedStart,
                         Instant inBedEnd,
                         Double totalH,
                         Double coreH,
                         Double deepH,
                         Double remH,
                         Double awakeH) {
}