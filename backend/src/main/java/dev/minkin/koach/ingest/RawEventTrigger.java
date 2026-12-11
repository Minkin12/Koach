package dev.minkin.koach.ingest;

import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
@RequiredArgsConstructor
class RawEventTrigger {
    private final RawEventDispatcher dispatcher;

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(RawEventStored event) {
        dispatcher.processPending();     // claims pending rows with SKIP LOCKED
    }

    @Scheduled(fixedDelayString = "PT1M")
    public void sweep() {
        dispatcher.processPending();
    }
}
