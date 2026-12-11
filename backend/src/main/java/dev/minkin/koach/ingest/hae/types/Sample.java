package dev.minkin.koach.ingest.hae.types;

import dev.minkin.koach.ingest.DeviceSource;

import java.time.Instant;

public record Sample(String metric, Instant ts, Instant tsEnd, double value, DeviceSource source) {

    public static Sample at(String metric, Instant ts, double value, DeviceSource source) {
        return new Sample(metric, ts, null, value, source);
    }
}
