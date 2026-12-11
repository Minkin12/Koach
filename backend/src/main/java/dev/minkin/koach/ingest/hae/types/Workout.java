package dev.minkin.koach.ingest.hae.types;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record Workout(
        String id,
        String name,                           // "Outdoor Walk", "Elliptical"
        String start,
        String end,
        Double duration,                       // seconds
        String location,
        Boolean isIndoor,
        SourceRef source,
        Quantity activeEnergyBurned,
        Quantity totalEnergy,
        Quantity distance,
        Quantity avgHeartRate,
        Quantity maxHeartRate,
        Quantity effortScore,
        Quantity intensity,
        List<DataPoint> heartRateData,
        List<DataPoint> heartRateRecovery,
        List<DataPoint> activeEnergy,
        List<DataPoint> stepCount) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SourceRef(String name, String identifier) {}
}
