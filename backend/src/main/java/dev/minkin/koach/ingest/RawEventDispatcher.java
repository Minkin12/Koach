package dev.minkin.koach.ingest;

import dev.minkin.koach.jobs.JobLock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;


@Component
@RequiredArgsConstructor
@Slf4j
class RawEventDispatcher {

    private final RawEventRepository rawEventsRepo;
    private final RawEventProcessor processor;
    private final JobLock jobLock;

    private static final int MAX_ATTEMPTS = 5;
    private static final int BATCH_SIZE = 100;

    public void processPending() {
        jobLock.runExclusive("raw-event-dispatch", Duration.ofMinutes(10), this::drainBatch);
    }

    private void drainBatch() {
        for (RawEvent event : rawEventsRepo.findPending(MAX_ATTEMPTS, BATCH_SIZE)) {
            try {
                processor.process(event);
            } catch (RuntimeException e) {
                log.warn("Raw event {} failed", event.id(), e);
                rawEventsRepo.markFailed(event.id(), e.toString());
            }
        }
    }
}
