package dev.minkin.koach.ingest.liftosaur;

import dev.minkin.koach.PostgresIntegrationTest;
import dev.minkin.koach.configuration.KoachProperties;
import dev.minkin.koach.ingest.IngestService;
import dev.minkin.koach.ingest.liftosaur.types.HistoryPage;
import dev.minkin.koach.ingest.liftosaur.types.HistoryRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.notNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The sync job against the real IngestService and Postgres, with the Liftosaur HTTP client mocked.
 * Stored events are processed by the dispatcher in the background like in production; these tests
 * only assert on raw_event and sync_cursor, which the job owns.
 */
class LiftosaurSyncJobTests extends PostgresIntegrationTest {

    private static final ZoneId ZONE = ZoneId.of("America/New_York");
    private static final int LOOKBACK_DAYS = 30;

    @Autowired
    private IngestService ingest;

    @Autowired
    private ObjectMapper objectMapper;

    private LiftosaurClient client;
    private LiftosaurSyncJob job;

    @BeforeEach
    void setUp() {
        truncateAll();
        client = mock(LiftosaurClient.class);
        job = newJob("lftsk_test");
    }

    // ---------- first run: backfill, then window ----------

    @Test
    void firstRunBackfillsEveryPageThenStoresTheWindow() {
        when(client.fetchWorkoutHistory(isNull(), isNull())).thenReturn(page(records(0, 20), 999L));
        when(client.fetchWorkoutHistory(isNull(), eq(999L))).thenReturn(page(records(20, 40), null));
        when(client.fetchWorkoutHistory(notNull(), isNull())).thenReturn(page(records(0, 5), null));

        job.sync();

        assertThat(count("SELECT count(*) FROM raw_event WHERE source = 'liftosaur' AND kind = 'history'")).isEqualTo(3);
        assertThat(count("SELECT count(*) FROM raw_event WHERE payload->>'windowStart' IS NULL"))
                .as("one backfill event per page, without a window")
                .isEqualTo(2);
        assertThat(count("SELECT count(*) FROM raw_event WHERE payload->>'windowStart' = '" + expectedWindowStart() + "'"))
                .isEqualTo(1);
        assertThat(count("SELECT sum(jsonb_array_length(payload->'records')) FROM raw_event WHERE payload->>'windowStart' IS NULL"))
                .as("backfill pages together hold the whole history")
                .isEqualTo(40);
        assertThat(cursor()).isEqualTo("window:" + expectedWindowStart());
    }

    @Test
    void theWindowStartsLookbackDaysAgoInLocalTime() {
        when(client.fetchWorkoutHistory(any(), any())).thenReturn(page(List.of(), null));

        job.sync();

        verify(client).fetchWorkoutHistory(eq(expectedWindowStart()), isNull());
    }

    // ---------- later runs: window only ----------

    @Test
    void afterBackfillOnlyTheWindowIsFetched() {
        markBackfilled();
        when(client.fetchWorkoutHistory(notNull(), isNull())).thenReturn(page(records(0, 5), null));

        job.sync();

        verify(client, never()).fetchWorkoutHistory(isNull(), any());
        assertThat(count("SELECT count(*) FROM raw_event")).isEqualTo(1);
    }

    @Test
    void anUnchangedWindowStoresNoNewEventButStillUpdatesTheCursor() {
        markBackfilled();
        when(client.fetchWorkoutHistory(notNull(), isNull())).thenReturn(page(records(0, 5), null));

        job.sync();
        job.sync();

        assertThat(count("SELECT count(*) FROM raw_event")).isEqualTo(1);
        assertThat(cursor()).isEqualTo("window:" + expectedWindowStart());
    }

    @Test
    void aChangedWindowStoresANewEvent() {
        markBackfilled();
        when(client.fetchWorkoutHistory(notNull(), isNull()))
                .thenReturn(page(records(0, 5), null))
                .thenReturn(page(records(0, 6), null));     // a workout was logged in between

        job.sync();
        job.sync();

        assertThat(count("SELECT count(*) FROM raw_event")).isEqualTo(2);
    }

    @Test
    void windowPagesAreCombinedIntoOneEvent() {
        markBackfilled();
        when(client.fetchWorkoutHistory(notNull(), isNull())).thenReturn(page(records(0, 3), 111L));
        when(client.fetchWorkoutHistory(notNull(), eq(111L))).thenReturn(page(records(3, 7), null));

        job.sync();

        assertThat(count("SELECT count(*) FROM raw_event")).isEqualTo(1);
        assertThat(count("SELECT jsonb_array_length(payload->'records') FROM raw_event")).isEqualTo(7);
        assertThat(jdbc.sql("SELECT payload->'records'->0->>'id' FROM raw_event").query(String.class).single())
                .as("records keep the API's order")
                .isEqualTo(String.valueOf(CapturedHistory.records().getFirst().id()));
    }

    @Test
    void anEmptyWindowIsStillStored() {
        // The handler needs it to know nothing is missing (and its guard keeps it from deleting).
        markBackfilled();
        when(client.fetchWorkoutHistory(notNull(), isNull())).thenReturn(page(List.of(), null));

        job.sync();

        assertThat(count("SELECT count(*) FROM raw_event WHERE jsonb_array_length(payload->'records') = 0")).isEqualTo(1);
    }

    // ---------- backfill state ----------

    @Test
    void anInterruptedBackfillStartsOverAndDeduplicatesStoredPages() {
        when(client.fetchWorkoutHistory(isNull(), isNull())).thenReturn(page(records(0, 20), 999L));
        when(client.fetchWorkoutHistory(isNull(), eq(999L)))
                .thenThrow(new ResourceAccessException("connection reset"))     // first run dies on page 2
                .thenReturn(page(records(20, 40), null));
        when(client.fetchWorkoutHistory(notNull(), isNull())).thenReturn(page(records(0, 5), null));

        job.sync();
        assertThat(cursor()).isEqualTo("backfill");
        assertThat(count("SELECT count(*) FROM raw_event")).isEqualTo(1);

        job.sync();
        verify(client, times(2)).fetchWorkoutHistory(isNull(), isNull());
        assertThat(count("SELECT count(*) FROM raw_event"))
                .as("page 1 again (duplicate, skipped), page 2, window")
                .isEqualTo(3);
        assertThat(cursor()).startsWith("window:");
    }

    @Test
    void aSinglePageHistoryMarksBackfillDoneImmediately() {
        when(client.fetchWorkoutHistory(isNull(), isNull())).thenReturn(page(records(0, 40), null));
        when(client.fetchWorkoutHistory(notNull(), isNull())).thenReturn(page(records(0, 5), null));

        job.sync();
        job.sync();

        verify(client, times(1)).fetchWorkoutHistory(isNull(), isNull());
    }

    // ---------- failures ----------

    @Test
    void aRejectedKeyStoresNothing() {
        markBackfilled();
        when(client.fetchWorkoutHistory(any(), any())).thenThrow(unauthorized());

        job.sync();      // logs a warning, doesn't throw

        assertThat(count("SELECT count(*) FROM raw_event")).isZero();
        assertThat(cursor()).isEqualTo("window:2026-01-01");
    }

    @Test
    void aFailureOnALaterWindowPageStoresNothing() {
        markBackfilled();
        when(client.fetchWorkoutHistory(notNull(), isNull())).thenReturn(page(records(0, 3), 111L));
        when(client.fetchWorkoutHistory(notNull(), eq(111L))).thenThrow(new ResourceAccessException("timeout"));

        job.sync();

        assertThat(count("SELECT count(*) FROM raw_event")).as("never a partial window").isZero();
    }

    @Test
    void withoutATokenTheJobDoesNothing() {
        LiftosaurSyncJob unconfigured = newJob("  ");

        unconfigured.sync();

        verifyNoInteractions(client);
        assertThat(count("SELECT count(*) FROM raw_event")).isZero();
        assertThat(count("SELECT count(*) FROM sync_cursor")).isZero();
    }

    // ---------- helpers ----------

    private LiftosaurSyncJob newJob(String token) {
        KoachProperties props = new KoachProperties("test-token", ZONE.getId(),
                new KoachProperties.Liftosaur(token, "https://liftosaur.test/api/v1", "/history", LOOKBACK_DAYS),
                new KoachProperties.Imports("/imports", new KoachProperties.AppleHealth(List.of())));
        return new LiftosaurSyncJob(jobLock, client, ingest, objectMapper, props);
    }

    private static LocalDate expectedWindowStart() {
        return LocalDate.now(ZONE).minusDays(LOOKBACK_DAYS);
    }

    private void markBackfilled() {
        jdbc.sql("INSERT INTO sync_cursor (source, cursor) VALUES ('liftosaur', 'window:2026-01-01')").update();
    }

    private String cursor() {
        return ingest.getSyncCursor("liftosaur").orElse(null);
    }

    private static HistoryPage page(List<HistoryRecord> records, Long nextCursor) {
        return new HistoryPage(new HistoryPage.Data(records, nextCursor != null, nextCursor));
    }

    /** Real fixture records [from, to), newest first like the API. */
    private static List<HistoryRecord> records(int from, int to) {
        return CapturedHistory.records().subList(from, to).stream()
                .map(r -> new HistoryRecord(r.id(), r.text()))
                .toList();
    }

    private static HttpClientErrorException unauthorized() {
        return HttpClientErrorException.create(HttpStatus.UNAUTHORIZED, "Unauthorized", HttpHeaders.EMPTY,
                "{\"error\":\"invalid key\"}".getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
    }
}
