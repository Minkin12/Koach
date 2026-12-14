package dev.minkin.koach.ingest.hae;

import java.util.Map;
import java.util.function.DoubleUnaryOperator;

record MetricMapping(String metric, String expectedUnits, DoubleUnaryOperator converter) {
    double convert(double v) { return converter.applyAsDouble(v); }
    void requireUnits(String units) {
        if (!expectedUnits.equals(units)) {
            throw new IllegalStateException("Expected " + expectedUnits + " for " + metric + " but got " + units);
        }
    }
}

final class HaeMetrics {
    static final Map<String, MetricMapping> MAPPINGS = Map.ofEntries(
            Map.entry("heart_rate", new MetricMapping("hr_bpm", "count/min", v -> v)),
            Map.entry("heart_rate_variability", new MetricMapping("hrv_ms", "ms", v -> v)),
            Map.entry("resting_heart_rate", new MetricMapping("rhr_bpm", "count/min", v -> v)),
            Map.entry("respiratory_rate", new MetricMapping("resp_rate", "count/min", v -> v)),
            Map.entry("step_count", new MetricMapping("steps", "count", v -> v)),
            Map.entry("active_energy", new MetricMapping("active_kcal", "kcal", v -> v)),
            Map.entry("apple_sleeping_wrist_temperature",
                    new MetricMapping("wrist_temp_c", "degF", f -> (f - 32) * 5 / 9)),
            Map.entry("dietary_energy", new MetricMapping("dietary_kcal", "kcal", v -> v)),
            Map.entry("protein", new MetricMapping("protein_g", "g", v -> v)),
            Map.entry("carbohydrates", new MetricMapping("carbs_g", "g", v -> v)),
            Map.entry("total_fat", new MetricMapping("fat_g", "g", v -> v)),
            Map.entry("fiber", new MetricMapping("fiber_g", "g", v -> v)),
            Map.entry("weight_body_mass", new MetricMapping("weight_lb", "lb", v -> v)),
            Map.entry("body_fat_percentage", new MetricMapping("body_fat_pct", "%", v -> v)),
            Map.entry("lean_body_mass", new MetricMapping("lean_mass_lb", "lb", v -> v)));
}