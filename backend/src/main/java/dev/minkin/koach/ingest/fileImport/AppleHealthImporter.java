package dev.minkin.koach.ingest.fileImport;

import dev.minkin.koach.activity.WorkoutRecord;
import dev.minkin.koach.activity.WorkoutWriter;
import dev.minkin.koach.configuration.KoachProperties;
import dev.minkin.koach.metrics.SleepNight;
import dev.minkin.koach.metrics.SleepWriter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Imports history from an Apple Health export.zip for the time before Health Auto Export started,
 * using the same metrics, units and sources as HAE:
 * <ol>
 *   <li>cutoffs: where HAE's data starts, per metric, for sleep and for workouts;</li>
 *   <li>stream the file: per-minute readings into import_staging, sleep/workouts/efforts into memory;</li>
 *   <li>aggregate each metric into one value per minute (SQL);</li>
 *   <li>assemble sleep nights and write them; build workouts and write them.</li>
 * </ol>
 * ImportService deletes the staging rows afterwards.
 */
@Component
@Slf4j
class AppleHealthImporter implements FileImporter {

    private final StagingRepository staging;
    private final SleepWriter sleepWriter;
    private final WorkoutWriter workoutWriter;
    private final List<String> excludedSources;
    private final ZoneId zone;

    AppleHealthImporter(StagingRepository staging, SleepWriter sleepWriter, WorkoutWriter workoutWriter,
                        KoachProperties props) {
        this.staging = staging;
        this.sleepWriter = sleepWriter;
        this.workoutWriter = workoutWriter;
        this.excludedSources = props.imports().appleHealth().excludedSources();
        this.zone = ZoneId.of(props.timezone());
    }

    @Override
    public ImportType type() {
        return ImportType.APPLE_HEALTH;
    }

    @Override
    public ImportResult importFile(long importId, Path file) throws Exception {
        Instant started = Instant.now();

        // Cutoffs first: once rows are inserted, "earliest stored" would include imported data.
        Map<String, Instant> cutoffs = staging.cutoffs(AppleHealthTypes.METRICS.keySet());
        LocalDate sleepCutoff = staging.sleepCutoff();
        Instant workoutCutoff = staging.workoutCutoff();

        AppleHealthReader.Result read = new AppleHealthReader(excludedSources).read(file, staging.sink(importId));
        log.info("Import {}: {} records read, {} staged, {} sleep segments, {} workouts", importId, read.records,
                read.staged.values().stream().mapToLong(Long::longValue).sum(), read.sleep.size(), read.workouts.size());

        Map<String, Integer> inserted = new TreeMap<>();
        long rows = 0;
        for (var metric : AppleHealthTypes.METRICS.entrySet()) {
            if (!read.staged.containsKey(metric.getKey())) {
                continue;
            }
            int count = staging.aggregate(importId, metric.getKey(), metric.getValue(), cutoffs.get(metric.getKey()));
            inserted.put(metric.getKey(), count);
            rows += count;
            log.info("Import {}: {} → {} rows", importId, metric.getKey(), count);
        }

        int nights = 0;
        for (SleepNight night : AppleHealthSleep.nights(read.sleep, zone)) {
            if (sleepCutoff == null || night.night().isBefore(sleepCutoff)) {
                sleepWriter.upsert(night);
                nights++;
            }
        }
        log.info("Import {}: {} sleep nights", importId, nights);

        int workouts = 0;
        for (AppleHealthReader.ExportedWorkout exported : read.workouts) {
            if (workoutCutoff == null || exported.start().isBefore(workoutCutoff)) {
                WorkoutRecord record = AppleHealthWorkouts.toRecord(exported, read.efforts);
                workoutWriter.upsert(record);
                workouts++;
            }
        }
        log.info("Import {}: {} workouts", importId, workouts);

        inserted.put("sleep_night", nights);
        inserted.put("workout", workouts);
        rows += nights + workouts;

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("records", read.records);
        details.put("cutoffs", cutoffsForDetails(cutoffs, sleepCutoff, workoutCutoff));
        details.put("staged", read.staged);
        details.put("inserted", inserted);
        details.put("skippedBySourceRule", read.skippedBySourceRule);
        details.put("excludedSources", read.excludedSources);
        details.put("seconds", Duration.between(started, Instant.now()).toSeconds());
        return new ImportResult(rows, details);
    }

    /** Every metric listed: its cutoff, or "none" when HAE has no data for it (whole history imported). */
    private static Map<String, String> cutoffsForDetails(Map<String, Instant> cutoffs, LocalDate sleep, Instant workouts) {
        Map<String, String> out = new TreeMap<>();
        AppleHealthTypes.METRICS.keySet().forEach(m -> out.put(m, cutoffs.containsKey(m) ? cutoffs.get(m).toString() : "none"));
        out.put("sleep_night", sleep == null ? "none" : sleep.toString());
        out.put("workout", workouts == null ? "none" : workouts.toString());
        return out;
    }
}
