package dev.minkin.koach.metrics;

import dev.minkin.koach.ingest.DeviceSource;

import java.time.Instant;
import java.time.LocalDate;

/** One night of sleep; {@code night} is the local date of the wake-up morning (as HAE dates it). Stages are null when unknown. */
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