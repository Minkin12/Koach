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
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.DoubleUnaryOperator;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Streams an Apple Health export.zip (never unzipped, never loaded whole) and passes every reading
 * Koach imports to a {@link StagingSink}, converted to Koach units and canonical sources.
 * Sleep segments and workouts are not handled here yet.
 */
@Slf4j
final class AppleHealthReader {

    /** Same format HAE uses: "2026-12-10 07:53:00 -0500". */
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss Z");
    private static final long PROGRESS_EVERY = 500_000;

    private final Set<String> excludedSources;

    AppleHealthReader(Collection<String> excludedSources) {
        this.excludedSources = excludedSources.stream().map(AppleHealthReader::normalize).collect(Collectors.toSet());
    }

    /** What was read; becomes part of import_file.details. */
    static final class Stats {
        long records;
        final Map<String, Long> staged = new TreeMap<>();
        final Map<String, Long> skippedBySourceRule = new TreeMap<>();
        final Map<String, Long> excludedSources = new TreeMap<>();
    }

    Stats read(Path zipFile, StagingSink sink) throws IOException, XMLStreamException {
        Stats stats = new Stats();
        try (ZipFile zip = new ZipFile(zipFile.toFile())) {
            ZipEntry entry = ImportFormats.appleHealthXml(zip)
                    .orElseThrow(() -> new IllegalStateException("No export.xml in " + zipFile.getFileName()));
            try (InputStream in = zip.getInputStream(entry)) {
                XMLStreamReader xml = ImportFormats.xmlInputFactory().createXMLStreamReader(in);
                try {
                    while (xml.hasNext()) {
                        if (xml.next() == XMLStreamConstants.START_ELEMENT && xml.getLocalName().equals("Record")) {
                            record(xml, sink, stats);
                        }
                    }
                } finally {
                    xml.close();
                }
            }
        }
        sink.close();
        return stats;
    }

    private void record(XMLStreamReader xml, StagingSink sink, Stats stats) {
        if (++stats.records % PROGRESS_EVERY == 0) {
            log.info("Apple Health import: {} records read", stats.records);
        }
        String type = xml.getAttributeValue(null, "type");
        AppleHealthTypes.RecordType recordType = AppleHealthTypes.TYPES.get(type);
        if (recordType == null) {
            return;                                                    // not imported: skip before reading more
        }

        String sourceName = xml.getAttributeValue(null, "sourceName");
        if (sourceName != null && excludedSources.contains(normalize(sourceName))) {
            stats.excludedSources.merge(sourceName, 1L, Long::sum);
            return;
        }
        DeviceSource source = HaeSources.canonical(sourceName);
        String metric = recordType.metricForSource().apply(source);
        if (metric == null) {
            stats.skippedBySourceRule.merge(shortName(type) + " from " + source.getValue(), 1L, Long::sum);
            return;
        }

        String unit = xml.getAttributeValue(null, "unit");
        DoubleUnaryOperator convert = recordType.units().get(unit);
        if (convert == null) {
            throw new IllegalStateException("Unexpected unit '" + unit + "' for " + shortName(type)
                    + " (expected one of " + recordType.units().keySet() + ")");
        }
        double value = convert.applyAsDouble(Double.parseDouble(xml.getAttributeValue(null, "value")));
        OffsetDateTime start = OffsetDateTime.parse(xml.getAttributeValue(null, "startDate"), DATE);
        OffsetDateTime end = OffsetDateTime.parse(xml.getAttributeValue(null, "endDate"), DATE);

        sink.add(metric, source.getValue(), start, end, value);
        stats.staged.merge(metric, 1L, Long::sum);
    }

    static String normalize(String sourceName) {
        return Normalizer.normalize(sourceName, Normalizer.Form.NFKC)
                .replace('’', '\'')
                .replace('‘', '\'')
                .toLowerCase(Locale.ROOT)
                .strip();
    }

    private static String shortName(String type) {
        return type.replace("HKQuantityTypeIdentifier", "").replace("HKCategoryTypeIdentifier", "");
    }
}
