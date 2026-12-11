package dev.minkin.koach.ingest.hae.types;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record HaePayload(Data data) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Data(List<Metric> metrics, List<Workout> workouts) {
        public List<Metric> metrics()   { return metrics == null ? List.of() : metrics; }
        public List<Workout> workouts() { return workouts == null ? List.of() : workouts; }
    }
}
