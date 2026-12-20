package dev.minkin.koach.ingest.fileImport;

import dev.minkin.koach.PostgresIntegrationTest;
import dev.minkin.koach.configuration.KoachProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

/**
 * The Apple Health importer against a real Postgres, using the hand-written fixture
 * src/test/resources/apple-health/export.xml (comments in it explain each case).
 * HAE has already delivered hr_bpm and steps from 2026-12-07 10:00Z, which sets those cutoffs.
 */
class AppleHealthImporterTests extends PostgresIntegrationTest {

    private static final String HAE_START = "2026-12-07T10:00:00Z";

    @TempDir
    Path dir;

    @Autowired
    private StagingRepository stagingRepository;

    private AppleHealthImporter importer;
    private ImportResult result;

    @BeforeEach
    void importFixture() throws Exception {
        truncateAll();
        jdbc.sql("""
                INSERT INTO sample (metric, ts, value, source) VALUES
                    ('hr_bpm', CAST(:ts AS timestamptz), 70, 'apple_watch'),
                    ('steps',  CAST(:ts AS timestamptz), 30, 'apple_watch')
                """).param("ts", HAE_START).update();

        importer = new AppleHealthImporter(stagingRepository, props(List.of("James's iPhone")));
        result = importer.importFile(importFileRow("export.zip"), zip("export.zip", fixture()));
    }

    // ---------- per-minute rules ----------

    @Test
    void heartRateAveragesPerMinuteAndKeepsOneSource() {
        assertThat(values("hr_bpm")).containsExactly(
                "2024-03-01 13:00 65.000 apple_watch",     // 60 and 70 from the watch; Bluetooth's 90 dropped
                "2024-03-01 13:01 80.000 iphone",          // only the iPhone had a reading
                "2026-12-07 10:00 70.000 apple_watch");    // HAE's row, untouched
    }

    @Test
    void theScalesHeartRateIsStandingHeartRate() {
        assertThat(values("standing_hr_bpm")).containsExactly("2024-03-02 12:00 58.000 withings");
    }

    @Test
    void stepsAreSpreadOverTheirMinutesWithOneSourcePerMinute() {
        assertThat(values("steps")).containsExactly(
                "2024-03-01 14:00 100.000 apple_watch",    // the iPhone's share of this minute loses to the watch
                "2024-03-01 14:01 100.000 iphone",
                "2024-03-01 14:02 100.000 iphone",
                "2024-03-01 14:03 100.000 iphone",
                "2024-03-01 14:04 100.000 iphone",
                "2026-12-07 09:58 10.000 iphone",          // the record crossing HAE's start keeps only its earlier minutes
                "2026-12-07 09:59 10.000 iphone",
                "2026-12-07 10:00 30.000 apple_watch");    // HAE's row
    }

    @Test
    void nothingIsImportedFromHaeStartOn() {
        assertThat(count("SELECT count(*) FROM sample WHERE ts >= '" + HAE_START + "' AND value <> 70 AND value <> 30"))
                .isZero();
    }

    @Test
    void activeEnergyOnlyFromTheWatch() {
        assertThat(values("active_kcal")).containsExactly("2024-03-01 14:00 5.000 apple_watch");
        assertThat(result.details()).extractingByKey("skippedBySourceRule").isEqualTo(Map.of(
                "ActiveEnergyBurned from withings", 1L,
                "ActiveEnergyBurned from liftosaur", 1L,
                "BodyMass from myfitnesspal", 1L,
                "BodyMass from cal_ai", 1L));
    }

    @Test
    void nutritionSumsPerMinuteAndKeepsEachApp() {
        assertThat(values("dietary_kcal")).containsExactly(
                "2024-03-01 17:00 700.000 myfitnesspal",   // two entries in the same minute
                "2025-06-01 16:00 500.000 cal_ai");
        assertThat(values("protein_g")).containsExactly("2024-03-01 17:00 40.000 myfitnesspal");
    }

    // ---------- units ----------

    @Test
    void bodyMetricsInPoundsAndPercentWithoutAppEchoes() {
        assertThat(values("weight_lb")).containsExactly(
                "2019-12-22 15:41 210.000 other",          // manual entry in the Health app
                "2024-03-02 12:00 200.500 withings",
                "2024-03-03 12:00 198.416 withings");      // 90 kg
        assertThat(values("body_fat_pct")).containsExactly("2024-03-02 12:00 23.580 withings");   // 0.2358 in the file
        assertThat(values("lean_mass_lb")).containsExactly("2024-03-02 12:00 153.200 withings");
    }

    @Test
    void otherReadings() {
        assertThat(values("hrv_ms")).containsExactly("2024-03-01 12:00 45.500 apple_watch");
        assertThat(values("rhr_bpm")).containsExactly("2024-03-01 05:00 55.000 apple_watch");
        assertThat(values("resp_rate")).containsExactly("2024-03-01 08:00 14.000 apple_watch");
        assertThat(values("wrist_temp_c")).containsExactly("2024-03-01 05:10 37.000 apple_watch");   // 98.6 °F
    }

    // ---------- skipped ----------

    @Test
    void otherPeoplesDevicesAreExcluded() {
        assertThat(count("SELECT count(*) FROM sample WHERE ts < '2018-01-01'")).isZero();
        assertThat(result.details()).extractingByKey("excludedSources").isEqualTo(Map.of("James’s iPhone", 1L));
    }

    @Test
    void sleepWorkoutsAndUnmappedTypesAreNotImportedYet() {
        assertThat(count("SELECT count(*) FROM sleep_night")).isZero();
        assertThat(count("SELECT count(*) FROM workout")).isZero();
        assertThat(count("SELECT count(*) FROM sample WHERE metric NOT IN ("
                + "'hr_bpm','standing_hr_bpm','hrv_ms','rhr_bpm','resp_rate','wrist_temp_c','steps','active_kcal',"
                + "'dietary_kcal','protein_g','carbs_g','fat_g','fiber_g','weight_lb','body_fat_pct','lean_mass_lb')"))
                .isZero();
    }

    // ---------- result ----------

    @Test
    void resultCountsRowsAndRecordsCutoffs() {
        assertThat(result.rowsImported()).isEqualTo(23);
        assertThat(count("SELECT count(*) FROM sample")).isEqualTo(25);    // 23 + HAE's 2
        assertThat(result.details()).extractingByKey("records").isEqualTo(30L);

        @SuppressWarnings("unchecked")
        Map<String, String> cutoffs = (Map<String, String>) result.details().get("cutoffs");
        assertThat(cutoffs).containsEntry("hr_bpm", HAE_START).containsEntry("steps", HAE_START)
                .containsEntry("weight_lb", "none");
    }

    @Test
    void importingAgainAddsNothing() throws Exception {
        ImportResult again = importer.importFile(importFileRow("export-again.zip"), zip("export-again.zip", fixture()));

        assertThat(again.rowsImported()).isZero();
        assertThat(count("SELECT count(*) FROM sample")).isEqualTo(25);
    }

    @Test
    void anUnexpectedUnitFailsTheImport() throws IOException {
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <HealthData locale="en_US">
                 <Record type="HKQuantityTypeIdentifierBodyMass" sourceName="Withings" unit="st"
                         startDate="2024-03-02 07:00:00 -0500" endDate="2024-03-02 07:00:00 -0500" value="14.3"/>
                </HealthData>
                """;

        assertThatThrownBy(() -> importer.importFile(importFileRow("stone.zip"), zip("stone.zip", xml)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("'st'")
                .hasMessageContaining("BodyMass");
    }

    @Test
    void stagedRowsWaitForImportServiceToDeleteThem() {
        // The importer leaves staging alone; ImportService deletes it in finally (covered in ImportServiceTests).
        assertThat(count("SELECT count(*) FROM import_staging")).isEqualTo(23);       // one per accepted reading
    }

    // ---------- helpers ----------

    /** "yyyy-MM-dd HH:mm value source" in UTC, ordered by time then source. */
    private List<String> values(String metric) {
        return jdbc.sql("""
                        SELECT to_char(ts AT TIME ZONE 'UTC', 'YYYY-MM-DD HH24:MI') || ' '
                               || round(value::numeric, 3) || ' ' || source
                        FROM sample WHERE metric = :metric ORDER BY ts, source
                        """)
                .param("metric", metric)
                .query(String.class)
                .list();
    }

    private long importFileRow(String filename) {
        return jdbc.sql("""
                        INSERT INTO import_file (filename, size_bytes, sha256, type, status)
                        VALUES (:filename, 1, :sha, 'apple_health', 'running') RETURNING id
                        """)
                .param("filename", filename)
                .param("sha", filename)
                .query(Long.class)
                .single();
    }

    private static String fixture() throws IOException {
        return new ClassPathResource("apple-health/export.xml").getContentAsString(StandardCharsets.UTF_8);
    }

    private Path zip(String name, String xml) throws IOException {
        Path file = dir.resolve(name);
        try (OutputStream out = Files.newOutputStream(file); ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("apple_health_export/export.xml"));
            zip.write(xml.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return file;
    }

    private static KoachProperties props(List<String> excluded) {
        return new KoachProperties("test-token", "America/New_York",
                new KoachProperties.Liftosaur(null, "https://liftosaur.test/api/v1", "/history", 30),
                new KoachProperties.Imports("/imports", new KoachProperties.AppleHealth(excluded)));
    }
}
