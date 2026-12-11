package dev.minkin.koach.ingest;


import java.time.Instant;

public record RawEvent(long id, ExternalSource source, Kind kind, Instant receivedAt, String payload, int attempts
                       ) {
}