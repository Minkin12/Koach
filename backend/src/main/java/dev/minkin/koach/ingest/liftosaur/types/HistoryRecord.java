package dev.minkin.koach.ingest.liftosaur.types;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record HistoryRecord(Long id, String text) {
}
