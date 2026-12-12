package dev.minkin.koach.ingest.hae;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

class HaeMetricsTest {

    @Test
    void wristTemperatureIsConvertedToCelsius() {
        MetricMapping mapping = HaeMetrics.MAPPINGS.get("apple_sleeping_wrist_temperature");

        assertThat(mapping.metric()).isEqualTo("wrist_temp_c");
        assertThat(mapping.convert(98.6)).isCloseTo(37.0, within(1e-9));
        assertThat(mapping.convert(32.0)).isCloseTo(0.0, within(1e-9));
    }

    @Test
    void passThroughMetricsKeepTheirValue() {
        assertThat(HaeMetrics.MAPPINGS.get("heart_rate_variability").convert(54.3)).isEqualTo(54.3);
        assertThat(HaeMetrics.MAPPINGS.get("dietary_energy").convert(890)).isEqualTo(890);
    }

    @Test
    void matchingUnitsAreAccepted() {
        MetricMapping hrv = HaeMetrics.MAPPINGS.get("heart_rate_variability");
        assertThatCode(() -> hrv.requireUnits("ms")).doesNotThrowAnyException();
    }

    @Test
    void unexpectedUnitsFailLoudly() {
        MetricMapping hrv = HaeMetrics.MAPPINGS.get("heart_rate_variability");

        assertThatThrownBy(() -> hrv.requireUnits("s"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("hrv_ms")
                .hasMessageContaining("ms")
                .hasMessageContaining("s");
    }

    @Test
    void nullUnitsFailLoudly() {
        MetricMapping steps = HaeMetrics.MAPPINGS.get("step_count");
        assertThatThrownBy(() -> steps.requireUnits(null)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void everyHaeMetricMapsToADistinctCanonicalName() {
        Set<String> seen = new HashSet<>();
        HaeMetrics.MAPPINGS.values().forEach(m ->
                assertThat(seen.add(m.metric()))
                        .as("canonical metric %s is mapped twice", m.metric())
                        .isTrue());
    }

    @Test
    void bodyMetricsAreNotMappedBecauseWithingsOwnsThem() {
        assertThat(HaeMetrics.MAPPINGS).doesNotContainKeys(
                "weight_body_mass", "body_fat_percentage", "lean_body_mass", "body_mass_index");
    }
}
