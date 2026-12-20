package dev.minkin.koach.ingest.fileImport;

import dev.minkin.koach.ingest.DeviceSource;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.DoubleUnaryOperator;
import java.util.function.Function;


final class AppleHealthTypes {

    private AppleHealthTypes() {}

    enum Aggregation {
        /** Discrete readings (HRV, weight): truncated to the minute; two in one minute are averaged. */
        EACH,
        /** Averaged per minute and source; only the highest-priority source per minute is kept. */
        AVERAGE_ONE_SOURCE,
        /** Spread across the minutes they cover and summed per minute and source. */
        SUM,
        /** Like SUM, but only the highest-priority source per minute is kept (watch and phone both count steps). */
        SUM_ONE_SOURCE
    }

    /**
     * @param units           accepted units → converter into the Koach unit; any other unit fails the import
     * @param metricForSource the metric for a reading from this source, or null to skip it
     */
    record RecordType(Map<String, DoubleUnaryOperator> units, Function<DeviceSource, String> metricForSource) {

        static RecordType of(String metric, Map<String, DoubleUnaryOperator> units) {
            return new RecordType(units, source -> metric);
        }
    }

    private static final double KG_PER_LB = 0.45359237;
    private static final DoubleUnaryOperator SAME = v -> v;

    private static final Map<String, DoubleUnaryOperator> BPM = Map.of("count/min", SAME);
    private static final Map<String, DoubleUnaryOperator> KCAL = Map.of("Cal", SAME, "kcal", SAME, "kJ", v -> v / 4.184);
    private static final Map<String, DoubleUnaryOperator> GRAMS = Map.of("g", SAME);
    private static final Map<String, DoubleUnaryOperator> POUNDS = Map.of("lb", SAME, "kg", v -> v / KG_PER_LB);

    /** Metric → how it's aggregated. Every metric a RecordType can produce must be here. */
    static final Map<String, Aggregation> METRICS;

    /** HealthKit type identifier → how to import it. Types not listed are skipped. */
    static final Map<String, RecordType> TYPES;

    static {
        Map<String, Aggregation> metrics = new LinkedHashMap<>();
        metrics.put("hr_bpm", Aggregation.AVERAGE_ONE_SOURCE);
        metrics.put("standing_hr_bpm", Aggregation.EACH);
        metrics.put("hrv_ms", Aggregation.EACH);
        metrics.put("rhr_bpm", Aggregation.EACH);
        metrics.put("resp_rate", Aggregation.AVERAGE_ONE_SOURCE);
        metrics.put("wrist_temp_c", Aggregation.EACH);
        metrics.put("steps", Aggregation.SUM_ONE_SOURCE);
        metrics.put("active_kcal", Aggregation.SUM);
        metrics.put("dietary_kcal", Aggregation.SUM);
        metrics.put("protein_g", Aggregation.SUM);
        metrics.put("carbs_g", Aggregation.SUM);
        metrics.put("fat_g", Aggregation.SUM);
        metrics.put("fiber_g", Aggregation.SUM);
        metrics.put("weight_lb", Aggregation.EACH);
        metrics.put("body_fat_pct", Aggregation.EACH);
        metrics.put("lean_mass_lb", Aggregation.EACH);
        METRICS = Collections.unmodifiableMap(metrics);

        Map<String, RecordType> types = new LinkedHashMap<>();
        // The scale's reading at weigh-in is its own metric, never mixed into the watch's heart rate.
        types.put("HKQuantityTypeIdentifierHeartRate", new RecordType(BPM,
                source -> source == DeviceSource.WITHINGS ? "standing_hr_bpm" : "hr_bpm"));
        types.put("HKQuantityTypeIdentifierHeartRateVariabilitySDNN", RecordType.of("hrv_ms", Map.of("ms", SAME)));
        types.put("HKQuantityTypeIdentifierRestingHeartRate", RecordType.of("rhr_bpm", BPM));
        types.put("HKQuantityTypeIdentifierRespiratoryRate", RecordType.of("resp_rate", BPM));
        types.put("HKQuantityTypeIdentifierAppleSleepingWristTemperature", RecordType.of("wrist_temp_c",
                Map.of("degF", v -> (v - 32) * 5 / 9, "degC", SAME)));
        types.put("HKQuantityTypeIdentifierStepCount", RecordType.of("steps", Map.of("count", SAME)));
        // Only the watch measures energy; Withings, Liftosaur, Nike, GymLife write estimates (Liftosaur's double-count lifts).
        types.put("HKQuantityTypeIdentifierActiveEnergyBurned", new RecordType(KCAL,
                source -> source == DeviceSource.APPLE_WATCH ? "active_kcal" : null));
        types.put("HKQuantityTypeIdentifierDietaryEnergyConsumed", RecordType.of("dietary_kcal", KCAL));
        types.put("HKQuantityTypeIdentifierDietaryProtein", RecordType.of("protein_g", GRAMS));
        types.put("HKQuantityTypeIdentifierDietaryCarbohydrates", RecordType.of("carbs_g", GRAMS));
        types.put("HKQuantityTypeIdentifierDietaryFatTotal", RecordType.of("fat_g", GRAMS));
        types.put("HKQuantityTypeIdentifierDietaryFiber", RecordType.of("fiber_g", GRAMS));
        // Body metrics: MyFitnessPal and Cal AI write copies of Withings weigh-ins back into Health.
        types.put("HKQuantityTypeIdentifierBodyMass", new RecordType(POUNDS, bodyMetric("weight_lb")));
        types.put("HKQuantityTypeIdentifierLeanBodyMass", new RecordType(POUNDS, bodyMetric("lean_mass_lb")));
        // Export files store body fat as a fraction (0.2358, unit "%"); HAE sends percent (23.58). Store percent.
        types.put("HKQuantityTypeIdentifierBodyFatPercentage", new RecordType(
                Map.of("%", v -> v <= 1.0 ? v * 100 : v), bodyMetric("body_fat_pct")));
        TYPES = Collections.unmodifiableMap(types);
    }

    private static Function<DeviceSource, String> bodyMetric(String metric) {
        return source -> source == DeviceSource.MYFITNESSPAL || source == DeviceSource.CAL_AI ? null : metric;
    }

    /** SQL array literal of source values in priority order, e.g. ARRAY['apple_watch','withings',…]. */
    static String priorityArray() {
        StringBuilder sql = new StringBuilder("ARRAY[");
        DeviceSource[] sources = DeviceSource.values();
        for (int i = 0; i < sources.length; i++) {
            sql.append(i == 0 ? "" : ",").append('\'').append(sources[i].getValue()).append('\'');
        }
        return sql.append("]::text[]").toString();
    }
}
