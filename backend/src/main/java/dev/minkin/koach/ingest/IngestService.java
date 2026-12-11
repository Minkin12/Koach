package dev.minkin.koach.ingest;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class IngestService {
    private final RawEventRepository rawEvents;
    private final ApplicationEventPublisher events;

    @Transactional
    public void store(String source, String kind, String body, String hash) {
        rawEvents.insertRawEvent(source, kind, body, hash)
                .ifPresent(id -> events.publishEvent(new RawEventStored(id, source)));
    }
}
