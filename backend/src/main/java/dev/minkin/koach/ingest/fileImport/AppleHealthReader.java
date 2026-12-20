package dev.minkin.koach.ingest.fileImport;

import dev.minkin.koach.ingest.DeviceSource;
import dev.minkin.koach.ingest.hae.HaeSources;
import lombok.extern.slf4j.Slf4j;

import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.text.Normalizer;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.DoubleUnaryOperator;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Streams an Apple Health export.zip (never unzipped, never loaded whole).
 * Per-minute readings go to a {@link StagingSink}, converted to Koach units and canonical sources.
 * Sleep segments, workouts and effort ratings are few (tens of thousands at most) and are collected
 * in the returned {@link Result} for the importer to assemble.
 */
@Slf4j
final class AppleHealthReader {

    /** Same format HAE uses: "2026-12-10 07:53:00 -0500". */
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss Z");
    private static final long PROGRESS_EVERY = 500_000;

    static final String SLEEP = "HKCategoryTypeIdentifierSleepAnalysis";
    private static final String EFFORT = "HKQuantityTypeIdentifierWorkoutEffortScore";
    private static final String ESTIMATED_EFFORT = "HKQuantityTypeIdentifierEstimatedWorkoutEffortScore";
    private static final String MANUAL_ENTRY_SOURCE = "health";       // the Health app itself: entered by hand

    private static final Map<String, DoubleUnaryOperator> ENERGY_UNITS =
            Map.of("Cal", v -> v, "kcal", v -> v, "kJ", v -> v / 4.184);

    private final Set<String> excludedSources;

    AppleHealthReader(Collection<String> excludedSources) {
        this.excludedSources = excludedSources.stream().map(AppleHealthReader::normalize).collect(Collectors.toSet());
    }

    /** One sleep segment from the watch, e.g. HKCategoryValueSleepAnalysisAsleepDeep from 01:00 to 02:00. */
    record SleepSegment(String value, Instant start, Instant end) {}

    /** A workout as exported. {@code source} is already decided: "apple_watch" or "other" (manual entry). */
    record ExportedWorkout(String activityType, String source, Instant start, Instant end,
                           Boolean indoor, Double energyKcal, Double avgHrBpm) {}

    /** An effort rating (1–10); {@code estimated} = Apple's estimate rather than the user's own rating. */
    record EffortRating(Instant start, Instant end, double value, boolean estimated) {}

    /** What was read; counts become part of import_file.details. */
    static final class Result {
        long records;
        final Map<String, Long> staged = new TreeMap<>();
        final Map<String, Long> skippedBySourceRule = new TreeMap<>();
        final Map<String, Long> excludedSources = new TreeMap<>();
        final List<SleepSegment> sleep = new ArrayList<>();
        final List<ExportedWorkout> workouts = new ArrayList<>();
        final List<EffortRating> efforts = new ArrayList<>();
    }

    Result read(Path zipFile, StagingSink sink) throws IOException, XMLStreamException {
        Result result = new Result();
        try (ZipFile zip = new ZipFile(zipFile.toFile())) {
            ZipEntry entry = ImportFormats.appleHealthXml(zip)
                    .orElseThrow(() -> new IllegalStateException("No export.xml in " + zipFile.getFileName()));
            try (InputStream in = zip.getInputStream(entry)) {
                XMLStreamReader xml = ImportFormats.xmlInputFactory().createXMLStreamReader(in);
                try {
                    while (xml.hasNext()) {
                        if (xml.next() != XMLStreamConstants.START_ELEMENT) {
                            continue;
                        }
                        switch (xml.getLocalName()) {
                            case "Record" -> record(xml, sink, result);
                            case "Workout" -> workout(xml, result);
                            default -> { }
                        }
                    }
                } finally {
                    xml.close();
                }
            }
        }
        sink.close();
        return result;
    }

    // ---------- records ----------

    private void record(XMLStreamReader xml, StagingSink sink, Result result) {
        if (++result.records % PROGRESS_EVERY == 0) {
            log.info("Apple Health import: {} records read", result.records);
        }
        String type = xml.getAttributeValue(null, "type");
        AppleHealthTypes.RecordType recordType = AppleHealthTypes.TYPES.get(type);
        if (recordType == null && !SLEEP.equals(type) && !EFFORT.equals(type) && !ESTIMATED_EFFORT.equals(type)) {
            return;                                                    // not imported: skip before reading more
        }

        String sourceName = xml.getAttributeValue(null, "sourceName");
        if (isExcluded(sourceName)) {
            result.excludedSources.merge(sourceName, 1L, Long::sum);
            return;
        }
        DeviceSource source = HaeSources.canonical(sourceName);

        if (SLEEP.equals(type)) {
            sleepSegment(xml, source, result);
            return;
        }
        if (EFFORT.equals(type) || ESTIMATED_EFFORT.equals(type)) {
            result.efforts.add(new EffortRating(date(xml, "startDate"), date(xml, "endDate"),
                    Double.parseDouble(xml.getAttributeValue(null, "value")), ESTIMATED_EFFORT.equals(type)));
            return;
        }

        String metric = recordType.metricForSource().apply(source);
        if (metric == null) {
            result.skippedBySourceRule.merge(shortName(type) + " from " + source.getValue(), 1L, Long::sum);
            return;
        }
        String unit = xml.getAttributeValue(null, "unit");
        DoubleUnaryOperator convert = recordType.units().get(unit);
        if (convert == null) {
            throw new IllegalStateException("Unexpected unit '" + unit + "' for " + shortName(type)
                    + " (expected one of " + recordType.units().keySet() + ")");
        }
        double value = convert.applyAsDouble(Double.parseDouble(xml.getAttributeValue(null, "value")));
        sink.add(metric, source.getValue(),
                OffsetDateTime.parse(xml.getAttributeValue(null, "startDate"), DATE),
                OffsetDateTime.parse(xml.getAttributeValue(null, "endDate"), DATE),
                value);
        result.staged.merge(metric, 1L, Long::sum);
    }

    /** Only the watch measures sleep; iPhone records are bedtime-schedule "in bed" times, manual entries are rare. */
    private static void sleepSegment(XMLStreamReader xml, DeviceSource source, Result result) {
        if (source != DeviceSource.APPLE_WATCH) {
            result.skippedBySourceRule.merge("SleepAnalysis from " + source.getValue(), 1L, Long::sum);
            return;
        }
        result.sleep.add(new SleepSegment(xml.getAttributeValue(null, "value"),
                date(xml, "startDate"), date(xml, "endDate")));
    }

    // ---------- workouts ----------

    /**
     * Reads a {@code <Workout>} and its children (statistics, metadata) up to its closing tag.
     * Watch workouts and manual entries are kept. Liftosaur starts its workouts on the watch, so Health lists
     * them under Liftosaur; they are the watch's (heart rate, energy, effort) and stored as such, like HAE does.
     * Other apps (GymLife, Cal AI, 18Birdies, Nike Run Club) are skipped: the watch recorded those sessions too.
     */
    private void workout(XMLStreamReader xml, Result result) throws XMLStreamException {
        String activityType = xml.getAttributeValue(null, "workoutActivityType");
        String sourceName = xml.getAttributeValue(null, "sourceName");
        Instant start = date(xml, "startDate");
        Instant end = date(xml, "endDate");

        Boolean indoor = null;
        Double energyKcal = null;
        Double avgHr = null;
        int depth = 1;
        while (depth > 0 && xml.hasNext()) {
            int event = xml.next();
            if (event == XMLStreamConstants.END_ELEMENT) {
                depth--;
            } else if (event == XMLStreamConstants.START_ELEMENT) {
                depth++;
                switch (xml.getLocalName()) {
                    case "MetadataEntry" -> {
                        if ("HKIndoorWorkout".equals(xml.getAttributeValue(null, "key"))) {
                            indoor = "1".equals(xml.getAttributeValue(null, "value"));
                        }
                    }
                    case "WorkoutStatistics" -> {
                        String type = xml.getAttributeValue(null, "type");
                        if ("HKQuantityTypeIdentifierActiveEnergyBurned".equals(type)) {
                            energyKcal = energy(xml);
                        } else if ("HKQuantityTypeIdentifierHeartRate".equals(type)) {
                            avgHr = number(xml.getAttributeValue(null, "average"));
                        }
                    }
                    default -> { }
                }
            }
        }

        if (isExcluded(sourceName)) {
            result.excludedSources.merge(sourceName, 1L, Long::sum);
            return;
        }
        String source;
        DeviceSource device = HaeSources.canonical(sourceName);
        if (device == DeviceSource.APPLE_WATCH || device == DeviceSource.LIFTOSAUR) {
            source = DeviceSource.APPLE_WATCH.getValue();
        } else if (sourceName != null && normalize(sourceName).equals(MANUAL_ENTRY_SOURCE)) {
            source = DeviceSource.OTHER.getValue();
        } else {
            result.skippedBySourceRule.merge("Workout from " + sourceName, 1L, Long::sum);
            return;
        }
        result.workouts.add(new ExportedWorkout(activityType, source, start, end, indoor, energyKcal, avgHr));
    }

    private static Double energy(XMLStreamReader xml) {
        Double sum = number(xml.getAttributeValue(null, "sum"));
        String unit = xml.getAttributeValue(null, "unit");
        if (sum == null) {
            return null;
        }
        DoubleUnaryOperator convert = ENERGY_UNITS.get(unit);
        if (convert == null) {
            throw new IllegalStateException("Unexpected unit '" + unit + "' for workout energy");
        }
        return convert.applyAsDouble(sum);
    }

    // ---------- helpers ----------

    private boolean isExcluded(String sourceName) {
        return sourceName != null && excludedSources.contains(normalize(sourceName));
    }

    private static Instant date(XMLStreamReader xml, String attribute) {
        return OffsetDateTime.parse(xml.getAttributeValue(null, attribute), DATE).toInstant();
    }

    private static Double number(String text) {
        return text == null || text.isBlank() ? null : Double.parseDouble(text);
    }

    /**
     * How source names are compared: NFKC (non-breaking spaces etc.), curly apostrophes as straight ones
     * (NFKC leaves ’ alone; Apple writes "Matthew’s", config may say "Matthew's"), lower case, trimmed.
     */
    static String normalize(String sourceName) {
        return Normalizer.normalize(sourceName, Normalizer.Form.NFKC)
                .replace('\u2019', '\'')
                .replace('\u2018', '\'')
                .toLowerCase(Locale.ROOT)
                .strip();
    }

    private static String shortName(String type) {
        return type.replace("HKQuantityTypeIdentifier", "").replace("HKCategoryTypeIdentifier", "");
    }
}
