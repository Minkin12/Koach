package dev.minkin.koach.ingest;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

@Component
@Slf4j
class RawEventProcessor {

    private final Map<ExternalSource, RawEventHandler> handlers;
    private final RawEventRepository rawEventsRepo;

    RawEventProcessor(List<RawEventHandler> all, RawEventRepository rawEventsRepo) {
        Map<ExternalSource, RawEventHandler> map = new EnumMap<>(ExternalSource.class);
        log.debug("Registering {} raw event handlers", all);
        for (RawEventHandler handler : all) {
            RawEventHandler existing = map.putIfAbsent(handler.source(), handler);
            if (existing != null) {
                throw new IllegalStateException("Two handlers for " + handler.source().getValue() + ": "
                        + existing.getClass().getSimpleName() + " and "
                        + handler.getClass().getSimpleName());
            }
        }
        this.handlers = Collections.unmodifiableMap(map);
        this.rawEventsRepo = rawEventsRepo;
        log.info("Raw event handlers registered for {}", handlers.keySet());
    }

    @Transactional
    public void process(RawEvent event) {
        RawEventHandler handler = handlers.get(event.source());
        if (handler == null) {
            throw new IllegalStateException("No handler for source " + event.source());
        }
        handler.handle(event);
        rawEventsRepo.markProcessed(event.id());
    }
}
