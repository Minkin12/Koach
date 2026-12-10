package dev.minkin.koach.ingest;

import dev.minkin.koach.health.repository.types.RawEvent;

public interface RawEventHandler {
    String source();
    void handle(RawEvent rawEvent);
}
