package dev.minkin.koach.ingest;

import tools.jackson.databind.ObjectMapper;

public interface RawEventHandler {
    ExternalSource source();
    ObjectMapper objectMapper = new ObjectMapper();
    void handle(RawEvent rawEvent);
}
