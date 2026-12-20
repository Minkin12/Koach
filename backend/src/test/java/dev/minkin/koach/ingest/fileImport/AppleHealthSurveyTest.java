package dev.minkin.koach.ingest.fileImport;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Not a real test: a one-off survey of an Apple Health export, to settle the importer's mapping
 * (units, source names, body fat format, workout attributes, sleep values, record volumes).
 * Skipped unless pointed at a file:
 *
 * <pre>
 * ./mvnw test -Dtest=AppleHealthSurveyTest -Dsurvey.file=/Users/you/Downloads/export.zip
 * </pre>
 *
 * Reads with plain StAX, the same way the importer will. Prints only counts, names and a few
 * body-fat values: no other health data.
 */
@EnabledIfSystemProperty(named = "survey.file", matches = ".+")
class AppleHealthSurveyTest {

    private static final Set<String> INTERESTING = Set.of(
            "HKQuantityTypeIdentifierHeartRate",
            "HKQuantityTypeIdentifierHeartRateVariabilitySDNN",
            "HKQuantityTypeIdentifierRestingHeartRate",
            "HKQuantityTypeIdentifierRespiratoryRate",
            "HKQuantityTypeIdentifierAppleSleepingWristTemperature",
            "HKQuantityTypeIdentifierStepCount",
            "HKQuantityTypeIdentifierActiveEnergyBurned",
            "HKQuantityTypeIdentifierDietaryEnergyConsumed",
            "HKQuantityTypeIdentifierDietaryProtein",
            "HKQuantityTypeIdentifierDietaryCarbohydrates",
            "HKQuantityTypeIdentifierDietaryFatTotal",
            "HKQuantityTypeIdentifierDietaryFiber",
            "HKQuantityTypeIdentifierBodyMass",
            "HKQuantityTypeIdentifierBodyFatPercentage",
            "HKQuantityTypeIdentifierLeanBodyMass",
            "HKCategoryTypeIdentifierSleepAnalysis");

    @Test
    void survey() throws IOException, XMLStreamException {
        Path file = Path.of(System.getProperty("survey.file"));

        Map<String, Stats> byTypeSourceUnit = new TreeMap<>();
        Map<String, Long> otherTypes = new TreeMap<>();
        Map<String, Long> sleepValues = new TreeMap<>();
        Map<String, Long> workouts = new TreeMap<>();
        Set<String> workoutAttributes = new LinkedHashSet<>();
        Set<String> workoutChildren = new LinkedHashSet<>();
        Set<String> effortTypes = new LinkedHashSet<>();
        List<String> bodyFatSamples = new ArrayList<>();
        long records = 0;

        try (ZipFile zip = new ZipFile(file.toFile())) {
            ZipEntry entry = ImportFormats.appleHealthXml(zip)
                    .orElseThrow(() -> new IllegalStateException("No export.xml in " + file));
            System.out.printf("%nexport.xml: %s (%,d MB uncompressed)%n", entry.getName(), entry.getSize() / 1_000_000);

            try (InputStream in = zip.getInputStream(entry)) {
                XMLStreamReader r = ImportFormats.xmlInputFactory().createXMLStreamReader(in);
                boolean inWorkout = false;
                while (r.hasNext()) {
                    int event = r.next();
                    if (event == XMLStreamConstants.END_ELEMENT && r.getLocalName().equals("Workout")) {
                        inWorkout = false;
                    }
                    if (event != XMLStreamConstants.START_ELEMENT) {
                        continue;
                    }
                    switch (r.getLocalName()) {
                        case "Record" -> {
                            records++;
                            String type = r.getAttributeValue(null, "type");
                            if (type != null && type.toLowerCase().contains("effort")) {
                                effortTypes.add(type);
                            }
                            if (!INTERESTING.contains(type)) {
                                otherTypes.merge(type, 1L, Long::sum);
                                continue;
                            }
                            String key = type.replace("HKQuantityTypeIdentifier", "").replace("HKCategoryTypeIdentifier", "")
                                    + " | " + r.getAttributeValue(null, "sourceName")
                                    + " | " + r.getAttributeValue(null, "unit");
                            byTypeSourceUnit.computeIfAbsent(key, k -> new Stats())
                                    .add(r.getAttributeValue(null, "startDate"));
                            if (type.equals("HKCategoryTypeIdentifierSleepAnalysis")) {
                                sleepValues.merge(r.getAttributeValue(null, "value"), 1L, Long::sum);
                            }
                            if (type.equals("HKQuantityTypeIdentifierBodyFatPercentage") && bodyFatSamples.size() < 5) {
                                bodyFatSamples.add(r.getAttributeValue(null, "value") + " " + r.getAttributeValue(null, "unit"));
                            }
                        }
                        case "Workout" -> {
                            inWorkout = true;
                            workouts.merge(r.getAttributeValue(null, "workoutActivityType")
                                    + " | " + r.getAttributeValue(null, "sourceName"), 1L, Long::sum);
                            for (int i = 0; i < r.getAttributeCount(); i++) {
                                workoutAttributes.add(r.getAttributeLocalName(i));
                            }
                        }
                        default -> {
                            if (inWorkout) {
                                String child = r.getLocalName();
                                String type = r.getAttributeValue(null, "type");
                                String key = r.getAttributeValue(null, "key");
                                workoutChildren.add(child + (type != null ? " " + type : "") + (key != null ? " " + key : ""));
                            }
                        }
                    }
                }
                r.close();
            }
        }

        System.out.printf("%n%,d records%n", records);
        System.out.println("\n== Mapped types: type | source | unit -> count, first .. last ==");
        byTypeSourceUnit.forEach((k, s) -> System.out.printf("%-90s %,12d  %s .. %s%n", k, s.count, s.first, s.last));
        System.out.println("\n== Sleep values ==");
        sleepValues.forEach((k, v) -> System.out.printf("%-60s %,d%n", k, v));
        System.out.println("\n== Body fat samples (fraction or percent?) ==");
        bodyFatSamples.forEach(System.out::println);
        System.out.println("\n== Workouts: activity type | source ==");
        workouts.forEach((k, v) -> System.out.printf("%-80s %,d%n", k, v));
        System.out.println("\n== Workout attributes (is there a UUID?) ==\n" + workoutAttributes);
        System.out.println("\n== Workout child elements ==");
        workoutChildren.forEach(System.out::println);
        System.out.println("\n== Effort-related record types ==\n" + effortTypes);
        System.out.println("\n== Other record types (skipped by the importer) ==");
        otherTypes.forEach((k, v) -> System.out.printf("%-70s %,d%n", k, v));
    }

    private static final class Stats {
        long count;
        String first;
        String last;

        void add(String date) {
            count++;
            if (date == null) return;
            if (first == null || date.compareTo(first) < 0) first = date;
            if (last == null || date.compareTo(last) > 0) last = date;
        }
    }
}
