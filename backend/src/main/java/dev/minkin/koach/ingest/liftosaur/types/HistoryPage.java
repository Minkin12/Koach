package dev.minkin.koach.ingest.liftosaur.types;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record HistoryPage(Data data) {
    public record Data(List<HistoryRecord> records, boolean hasMore, Long nextCursor) {}
}
