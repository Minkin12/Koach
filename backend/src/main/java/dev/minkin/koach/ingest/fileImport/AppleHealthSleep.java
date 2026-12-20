package dev.minkin.koach.ingest.fileImport;

import dev.minkin.koach.ingest.DeviceSource;
import dev.minkin.koach.ingest.fileImport.AppleHealthReader.SleepSegment;
import dev.minkin.koach.metrics.SleepNight;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns the watch's sleep segments into nights, the way HAE reports them:
 * <ol>
 *   <li>segments separated by less than 2 hours form one session;</li>
 *   <li>a session belongs to the night of the local date it ends (the wake-up morning);</li>
 *   <li>if a date has several sessions, the one with the most sleep is the night (naps are dropped);</li>
 *   <li>hours are summed per stage; sessions with only "asleep (unspecified)" (before iOS 16) get a total
 *       and null stages.</li>
 * </ol>
 */
final class AppleHealthSleep {

    private static final Duration SESSION_GAP = Duration.ofHours(2);
    private static final String PREFIX = "HKCategoryValueSleepAnalysis";

    private AppleHealthSleep() {}

    static List<SleepNight> nights(List<SleepSegment> segments, ZoneId zone) {
        List<SleepSegment> sorted = new ArrayList<>(segments);
        sorted.sort(Comparator.comparing(SleepSegment::start));

        Map<LocalDate, SleepNight> byNight = new LinkedHashMap<>();
        for (List<SleepSegment> session : sessions(sorted)) {
            SleepNight night = toNight(session, zone);
            if (night != null) {
                byNight.merge(night.night(), night, (a, b) -> b.totalH() > a.totalH() ? b : a);
            }
        }
        return List.copyOf(byNight.values());
    }

    private static List<List<SleepSegment>> sessions(List<SleepSegment> sorted) {
        List<List<SleepSegment>> sessions = new ArrayList<>();
        List<SleepSegment> current = new ArrayList<>();
        Instant currentEnd = null;
        for (SleepSegment segment : sorted) {
            if (currentEnd != null && Duration.between(currentEnd, segment.start()).compareTo(SESSION_GAP) >= 0) {
                sessions.add(current);
                current = new ArrayList<>();
                currentEnd = null;
            }
            current.add(segment);
            currentEnd = currentEnd == null || segment.end().isAfter(currentEnd) ? segment.end() : currentEnd;
        }
        if (!current.isEmpty()) {
            sessions.add(current);
        }
        return sessions;
    }

    /** Null if the session has no sleep at all (only in-bed or awake segments). */
    private static SleepNight toNight(List<SleepSegment> session, ZoneId zone) {
        double core = 0, deep = 0, rem = 0, unspecified = 0, awake = 0;
        boolean staged = false;
        Instant sleepStart = null, sleepEnd = null, inBedStart = null, inBedEnd = null;

        for (SleepSegment s : session) {
            double hours = Duration.between(s.start(), s.end()).toSeconds() / 3600.0;
            String value = s.value() == null ? "" : s.value().replace(PREFIX, "");
            switch (value) {
                case "AsleepCore" -> { core += hours; staged = true; }
                case "AsleepDeep" -> { deep += hours; staged = true; }
                case "AsleepREM" -> { rem += hours; staged = true; }
                case "AsleepUnspecified", "Asleep" -> unspecified += hours;
                case "Awake" -> awake += hours;
                case "InBed" -> {
                    inBedStart = min(inBedStart, s.start());
                    inBedEnd = max(inBedEnd, s.end());
                    continue;
                }
                default -> { continue; }                    // unknown future values: ignored, not fatal
            }
            if (!value.equals("Awake")) {
                sleepStart = min(sleepStart, s.start());
                sleepEnd = max(sleepEnd, s.end());
            }
        }

        double total = core + deep + rem + unspecified;
        if (total == 0 || sleepEnd == null) {
            return null;
        }
        return new SleepNight(
                sleepEnd.atZone(zone).toLocalDate(),
                DeviceSource.APPLE_WATCH,
                sleepStart,
                sleepEnd,
                inBedStart != null ? inBedStart : sleepStart,
                inBedEnd != null ? inBedEnd : sleepEnd,
                round(total),
                staged ? round(core) : null,
                staged ? round(deep) : null,
                staged ? round(rem) : null,
                round(awake));
    }

    private static Instant min(Instant a, Instant b) {
        return a == null || b.isBefore(a) ? b : a;
    }

    private static Instant max(Instant a, Instant b) {
        return a == null || b.isAfter(a) ? b : a;
    }

    /** sleep_night stores numeric(4,2). */
    private static double round(double hours) {
        return Math.round(hours * 100) / 100.0;
    }
}
