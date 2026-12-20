package dev.minkin.koach.metrics;

import dev.minkin.koach.ingest.DeviceSource;

import java.time.Instant;

/** One reading of one metric from one source, at minute resolution (ts_end only for raw Apple Health records). */
public record Sample(String metric, Instant ts, Instant tsEnd, double value, DeviceSource source) {

    public static Sample at(String metric, Instant ts, double value, DeviceSource source) {
        return new Sample(metric, ts, null, value, source);
    }
}
