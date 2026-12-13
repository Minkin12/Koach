package dev.minkin.koach.ingest.liftosaur;

import dev.minkin.koach.ingest.ExternalSource;
import dev.minkin.koach.ingest.Kind;
import dev.minkin.koach.ingest.RawEvent;
import dev.minkin.koach.ingest.RawEventHandler;
import dev.minkin.koach.ingest.liftosaur.types.HistoryRecord;
import dev.minkin.koach.ingest.liftosaur.types.LiftosaurWindow;
import dev.minkin.koach.ingest.liftosaur.types.LiftosaurWorkout;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Component
@Slf4j
public class LiftosaurEventHandler implements RawEventHandler {

    private final LiftosaurHistoryParser parser;

    public LiftosaurEventHandler() {
        this.parser = new LiftosaurHistoryParser();
    }

    @Override
    public ExternalSource source() {
        return ExternalSource.LIFTOSAUR;
    }

    @Override
    public void handle(RawEvent event) {
        if (event.kind() != Kind.HISTORY) {
            throw new IllegalStateException("Unexpected Liftosaur kind: " + event.kind());
        }

        LiftosaurWindow window = objectMapper.readValue(event.payload(), LiftosaurWindow.class);

        for (HistoryRecord record : window.records()) {
            LiftosaurWorkout workout = parser.parse(record.text());     // one workout at a time
            log.info("Liftosaur workout parsed: {}", workout);
        }
    }
}
