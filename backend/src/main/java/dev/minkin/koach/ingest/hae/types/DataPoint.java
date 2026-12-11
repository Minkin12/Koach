package dev.minkin.koach.ingest.hae.types;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
public record DataPoint(
        String date,
        String source,
        String units,
        Double qty,
        @JsonProperty("Min") Double min,
        @JsonProperty("Avg") Double avg,
        @JsonProperty("Max") Double max) {}
