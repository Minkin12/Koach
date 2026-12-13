package dev.minkin.koach.ingest.liftosaur;

import dev.minkin.koach.configuration.KoachProperties;
import dev.minkin.koach.ingest.ExternalSource;
import dev.minkin.koach.ingest.IngestService;
import dev.minkin.koach.ingest.Kind;
import dev.minkin.koach.ingest.liftosaur.types.HistoryPage;
import dev.minkin.koach.ingest.liftosaur.types.HistoryRecord;
import dev.minkin.koach.ingest.liftosaur.types.LiftosaurWindow;
import dev.minkin.koach.jobs.JobLock;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

@Component
@Slf4j
class LiftosaurSyncJob {

    private static final String BACKFILL_IN_PROGRESS = "backfill";
    private static final String BACKFILL_DONE = "backfilled";

    private final JobLock jobLock;
    private final LiftosaurClient client;
    private final IngestService ingest;
    private final ObjectMapper json;
    private final ZoneId zone;
    private final int lookbackDays;
    private final boolean configured;

    LiftosaurSyncJob(JobLock jobLock, LiftosaurClient client, IngestService ingest,
                     ObjectMapper json, KoachProperties props) {
        this.jobLock = jobLock;
        this.client = client;
        this.ingest = ingest;
        this.json = json;
        this.zone = ZoneId.of(props.timezone());
        this.lookbackDays = props.liftosaur().lookbackDays();
        String token = props.liftosaur().token();
        this.configured = token != null && !token.isBlank();
    }

    @Scheduled(cron = "0 5 * * * *", zone = "${koach.timezone}")
    void scheduled() {
        sync();
    }

    void sync() {
        if (!configured) {
            log.debug("Liftosaur sync skipped: koach.liftosaur.token is not set");
            return;
        }
        try {
            jobLock.runExclusive("liftosaur-sync", this::run);
        } catch (RestClientException e) {
            log.warn("Liftosaur sync failed, nothing stored; next run retries: {}", e.getMessage());
        }
    }

    private void run() {
        String state = ingest.getSyncCursor(ExternalSource.LIFTOSAUR.getValue()).orElse(null);
        if (state == null || state.equals(BACKFILL_IN_PROGRESS)) {
            backfill();
        }
        syncWindow();
    }

    private void backfill() {
        log.info("Liftosaur backfill starting");
        Long cursor = null;
        int pages = 0;
        do {
            HistoryPage.Data page = client.fetchWorkoutHistory(null, cursor).data();
            cursor = page.hasMore() ? page.nextCursor() : null;
            pages++;

            store(new LiftosaurWindow(null, page.records()),
                    cursor == null ? BACKFILL_DONE : BACKFILL_IN_PROGRESS);
        } while (cursor != null);
        log.info("Liftosaur backfill done: {} page(s)", pages);
    }

    private void syncWindow() {
        LocalDate start = LocalDate.now(zone).minusDays(lookbackDays);
        List<HistoryRecord> records = new ArrayList<>();
        Long cursor = null;
        do {
            HistoryPage.Data page = client.fetchWorkoutHistory(start, cursor).data();
            records.addAll(page.records());
            cursor = page.hasMore() ? page.nextCursor() : null;
        } while (cursor != null);

        boolean changed = store(new LiftosaurWindow(start, records), "window:" + start);
        log.info("Liftosaur sync: {} record(s) since {}, {}", records.size(), start,
                changed ? "stored" : "unchanged");
    }

    private boolean store(LiftosaurWindow envelope, String cursor) {
        String body = json.writeValueAsString(envelope);
        return ingest.storeFromSync(ExternalSource.LIFTOSAUR.getValue(), Kind.HISTORY.getValue(), body, cursor);
    }
}
