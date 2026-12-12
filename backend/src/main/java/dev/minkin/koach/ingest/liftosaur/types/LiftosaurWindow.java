package dev.minkin.koach.ingest.liftosaur.types;

import java.time.LocalDate;
import java.util.List;

public record LiftosaurWindow(LocalDate windowStart, List<HistoryRecord> records) {
}
