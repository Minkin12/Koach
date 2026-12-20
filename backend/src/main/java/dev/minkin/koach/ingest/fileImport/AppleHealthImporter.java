package dev.minkin.koach.ingest.fileImport;

import dev.minkin.koach.configuration.KoachProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Imports history from an Apple Health export.zip into sample, for the time before Health Auto Export
 * started (per-metric cutoffs), using the same metrics, units and sources as HAE.
 *
 * Stage 1 streams the readings into import_staging; stage 2 aggregates each metric into one value per minute
 * with SQL. ImportService deletes the staging rows afterwards. Sleep nights and workouts come next.
 */
@Component
@Slf4j
class AppleHealthImporter implements FileImporter {

    private final StagingRepository staging;
    private final List<String> excludedSources;

    AppleHealthImporter(StagingRepository staging, KoachProperties props) {
        this.staging = staging;
        this.excludedSources = props.imports().appleHealth().excludedSources();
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

        AppleHealthReader.Stats read = new AppleHealthReader(excludedSources).read(file, staging.sink(importId));
        log.info("Import {}: {} records read, {} staged", importId, read.records,
                read.staged.values().stream().mapToLong(Long::longValue).sum());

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

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("records", read.records);
        details.put("cutoffs", cutoffsForDetails(cutoffs));
        details.put("staged", read.staged);
        details.put("inserted", inserted);
        details.put("skippedBySourceRule", read.skippedBySourceRule);
        details.put("excludedSources", read.excludedSources);
        details.put("seconds", Duration.between(started, Instant.now()).toSeconds());
        return new ImportResult(rows, details);
    }

    /** Every metric listed: its cutoff, or "none" when HAE has no data for it (whole history imported). */
    private static Map<String, String> cutoffsForDetails(Map<String, Instant> cutoffs) {
        Map<String, String> out = new TreeMap<>();
        AppleHealthTypes.METRICS.keySet().forEach(m -> out.put(m, cutoffs.containsKey(m) ? cutoffs.get(m).toString() : "none"));
        return out;
    }
}
