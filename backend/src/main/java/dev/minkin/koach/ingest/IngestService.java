package dev.minkin.koach.ingest;

import dev.minkin.koach.util.Hashing;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

@Service
public class IngestService {
    private final RawEventRepository rawEvents;
    private final SyncCursorRepository syncCursors;
    private final ApplicationEventPublisher events;

public IngestService(RawEventRepository rawEvents, SyncCursorRepository syncCursors, ApplicationEventPublisher events) {
        this.rawEvents = rawEvents;
        this.syncCursors = syncCursors;
        this.events = events;
    }

    @Transactional
    public void store(String source, String kind, String body, String hash) {
        rawEvents.insertRawEvent(source, kind, body, hash)
                .ifPresent(id -> events.publishEvent(new RawEventStored(id, source)));
    }

    @Transactional
    public boolean storeFromSync(String source, String kind, String body, String cursor) {
        String hash = Hashing.sha256Hex(body);
        Optional<Long> id = rawEvents.insertRawEvent(source, kind,
                body, hash);
        id.ifPresent(i -> events.publishEvent(new RawEventStored(i, source)));
        syncCursors.upsert(source, cursor);
        return id.isPresent();
    }

    public Optional<String> getSyncCursor(String source) {
        return syncCursors.getCursor(source);
    }


}
