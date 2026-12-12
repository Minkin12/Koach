package dev.minkin.koach.ingest.liftosaur;

import dev.minkin.koach.ingest.ExternalSource;
import dev.minkin.koach.ingest.RawEvent;
import dev.minkin.koach.ingest.RawEventHandler;

public class LiftosaurEventHandler implements RawEventHandler {

    @Override
    public ExternalSource source() {
        return ExternalSource.LIFTOSAUR;
    }

    @Override
    public void handle(RawEvent event) {
       //todo: implement this method to handle Liftosaur events
    }
}
