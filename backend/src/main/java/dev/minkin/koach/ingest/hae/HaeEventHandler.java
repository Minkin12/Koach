package dev.minkin.koach.ingest.hae;

import dev.minkin.koach.activity.WorkoutRecord;
import dev.minkin.koach.activity.WorkoutWriter;
import dev.minkin.koach.metrics.Sample;
import dev.minkin.koach.metrics.SampleWriter;
import dev.minkin.koach.metrics.SleepWriter;
import dev.minkin.koach.ingest.*;
import dev.minkin.koach.ingest.hae.types.*;
import dev.minkin.koach.metrics.SleepNight;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Component
@Slf4j
class HaeEventHandler implements RawEventHandler {

    private static final DateTimeFormatter HAE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss Z");
    private static final Set<String> BODY_METRICS = Set.of("weight_lb", "body_fat_pct", "lean_mass_lb");


    private final ObjectMapper objectMapper;
    private final SampleWriter samples;
    private final SleepWriter sleep;
    private final WorkoutWriter workouts;

    public HaeEventHandler(ObjectMapper objectMapper, SampleWriter samples, SleepWriter sleep, WorkoutWriter workouts) {
        this.objectMapper = objectMapper;
        this.samples = samples;
        this.sleep = sleep;
        this.workouts = workouts;
    }

    @Override
    public ExternalSource source() {
        return ExternalSource.HEALTH_AUTO_EXPORT;
    }

    @Override
    public void handle(RawEvent event) {
        HaePayload payload = objectMapper.readValue(event.payload(), HaePayload.class);
        switch (event.kind()) {
            case METRICS -> handleMetrics(payload.data().metrics());
            case WORKOUTS -> handleWorkouts(payload.data().workouts());
            default -> throw new IllegalArgumentException("Unsupported kind " + event.kind());
        }
    }

    // ---------- metrics ----------

    private void handleMetrics(List<Metric> metrics) {
        List<Sample> batch = new ArrayList<>();
        for (Metric metric : metrics) {
            if ("sleep_analysis".equals(metric.name())) {
                List<SleepSummary> nights = objectMapper.convertValue(metric.data(), new TypeReference<>() {});
                nights.forEach(n -> sleep.upsert(toSleepNight(n)));
                continue;
            }
            MetricMapping mapping = HaeMetrics.MAPPINGS.get(metric.name());
            if (mapping == null) {
                continue;                                   // a metric Koach doesn't use (yet)
            }
            mapping.requireUnits(metric.units());           // fail loudly if units ever change
            List<DataPoint> points = objectMapper.convertValue(metric.data(), new TypeReference<>() {});
            for (DataPoint p : points) {
                Double value = p.qty() != null ? p.qty() : p.avg();   // heart rate uses Avg
                if (value == null) {
                    continue;
                }
                DeviceSource source = HaeSources.canonical(p.source());
                if (BODY_METRICS.contains(mapping.metric())
                        && (source == DeviceSource.MYFITNESSPAL || source == DeviceSource.CAL_AI)) {
                    continue;      // food apps copy Withings weigh-ins back into Apple Health
                }
                batch.add(Sample.at(
                        mapping.metric(),
                        toInstant(p.date()),
                        mapping.convert(value),
                        source));
            }
        }
        samples.insertAll(batch);                           // batchUpdate, ON CONFLICT DO NOTHING
    }

    // ---------- workouts ----------

    /**
     * Every workout is stored as the watch's, including the ones Liftosaur starts on the watch (Health lists
     * those under Liftosaur). Liftosaur's API has the sets but no heart rate, energy or effort; analysis pairs
     * the two rows by overlapping time.
     */
    private void handleWorkouts(List<Workout> list) {
        for (Workout w : list) {
            workouts.upsert(new WorkoutRecord(
                    DeviceSource.APPLE_WATCH.getValue(),
                    w.id(),
                    toInstant(w.start()),
                    toInstant(w.end()),
                    w.name(),
                    null, // No program in apple watch data, only in Liftosaur
                    null, // No day name in apple watch data, only in Liftosaur
                    qty(w.effortScore()),
                    qty(w.activeEnergyBurned()),
                    qty(w.avgHeartRate())));
        }
    }

    // ---------- helpers ----------

    private static Instant toInstant(String haeDate) {
        return OffsetDateTime.parse(haeDate, HAE_TIME).toInstant();
    }

    /** For optional fields: a night summary can lack in-bed (or even sleep) times. */
    private static Instant toInstantOrNull(String haeDate) {
        return haeDate == null || haeDate.isBlank() ? null : toInstant(haeDate);
    }

    private static LocalDate toLocalDate(String haeDate) {
        return OffsetDateTime.parse(haeDate, HAE_TIME).toLocalDate();
    }

    private static Double qty(Quantity q) {
        return q == null ? null : q.qty();
    }

    private SleepNight toSleepNight(SleepSummary s) {
        return new SleepNight(
                toLocalDate(s.date()),
                HaeSources.canonical(s.source()),
                toInstantOrNull(s.sleepStart()),
                toInstantOrNull(s.sleepEnd()),
                toInstantOrNull(s.inBedStart()),
                toInstantOrNull(s.inBedEnd()),
                s.totalSleep(),
                s.core(),
                s.deep(),
                s.rem(),
                s.awake());
    }
}