package dev.minkin.koach.ingest.liftosaur;

import dev.minkin.koach.ingest.liftosaur.types.LiftosaurExercise;
import dev.minkin.koach.ingest.liftosaur.types.LiftosaurSet;
import dev.minkin.koach.ingest.liftosaur.types.LiftosaurWorkout;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses one Liftohistory record ({@code HistoryRecord.text()}) into a {@link LiftosaurWorkout}.
 *
 * <pre>
 * // optional workout note
 * 2026-12-11 12:08:19 +00:00 / program: "…" / dayName: "…" / week: 4 / dayInWeek: 1 / duration: 2606s / exercises: {
 *   // optional exercise note
 *   Squat / 2x3 195lb / warmup: 1x5 95lb / target: 2x3 195lb 180s
 * }
 * </pre>
 *
 * Strict where it matters: performed and warmup sets must match the set grammar, otherwise a
 * {@link LiftosaurHistoryParseException} fails the event (a format change shows up as a raw_event error,
 * not as silently missing sets). Lenient where it doesn't: unknown header fields are ignored and
 * targets are kept as raw text.
 *
 * Pure and stateless; add {@code @Component} if you'd rather inject it than {@code new} it.
 */
public class LiftosaurHistoryParser {

    /** Exact by definition (1 lb = 0.45359237 kg). Only used if Liftosaur ever sends kg; everything is stored in lb. */
    private static final BigDecimal KG_PER_LB = new BigDecimal("0.45359237");

    /** Live API format: "2026-12-11 12:08:19 +00:00". The docs show ISO ("2026-03-01T10:00:00Z"); both are accepted. */
    private static final DateTimeFormatter LIVE_TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss xxx");

    private static final String EXERCISES_OPEN = "exercises: {";
    private static final String SECTION_SEPARATOR = " / ";

    /** "3x8", "1x5+", "3x8|7" */
    private static final Pattern SET_COUNT_REPS = Pattern.compile("^(\\d+)x(\\d+)(?:\\|(\\d+))?(\\+)?$");
    /** "185lb", "27.5lb", "60kg" */
    private static final Pattern WEIGHT = Pattern.compile("^(\\d+(?:\\.\\d+)?)(lb|kg)$");
    /** "@7", "@8.5", "@8+" */
    private static final Pattern RPE = Pattern.compile("^@(\\d+(?:\\.\\d+)?)\\+?$");
    /** "52s", "40s|35s", "?|35s" */
    private static final Pattern HOLD = Pattern.compile("^(\\?|\\d+s)(?:\\|(\\?|\\d+s))?$");
    /** "2606s" */
    private static final Pattern SECONDS = Pattern.compile("^(\\d+)s$");

    public LiftosaurWorkout parse(String text) {
        if (text == null || text.isBlank()) {
            throw new LiftosaurHistoryParseException("Empty record", text);
        }

        List<String> workoutNotes = new ArrayList<>();
        List<String> pendingExerciseNotes = new ArrayList<>();
        List<LiftosaurExercise> exercises = new ArrayList<>();
        Header header = null;
        boolean closed = false;

        for (String raw : text.split("\\R")) {
            String line = raw.strip();
            if (line.isEmpty()) {
                continue;
            }
            if (closed) {
                throw new LiftosaurHistoryParseException("Text after closing '}' (more than one workout in a record?)", line);
            }
            if (header == null) {
                if (line.startsWith("//")) {
                    workoutNotes.add(note(line));
                } else {
                    header = parseHeader(line);
                }
                continue;
            }
            if (line.equals("}")) {
                closed = true;
            } else if (line.startsWith("//")) {
                pendingExerciseNotes.add(note(line));
            } else {
                exercises.add(parseExercise(line, joinOrNull(pendingExerciseNotes)));
                pendingExerciseNotes.clear();
            }
        }

        if (header == null) {
            throw new LiftosaurHistoryParseException("No workout header", text);
        }
        if (!closed) {
            throw new LiftosaurHistoryParseException("Missing closing '}'", text);
        }

        return new LiftosaurWorkout(header.startedAt, header.duration, header.program, header.dayName,
                header.week, header.dayInWeek, joinOrNull(workoutNotes), List.copyOf(exercises));
    }

    // ---------- header ----------

    private record Header(Instant startedAt, Duration duration, String program, String dayName,
                          Integer week, Integer dayInWeek) {}

    private Header parseHeader(String line) {
        if (!line.endsWith(EXERCISES_OPEN)) {
            throw new LiftosaurHistoryParseException("Header must end with '" + EXERCISES_OPEN + "'", line);
        }
        String fields = line.substring(0, line.length() - EXERCISES_OPEN.length()).strip();
        if (fields.endsWith("/")) {
            fields = fields.substring(0, fields.length() - 1).strip();
        }

        List<String> parts = splitOutsideQuotes(fields, line);
        Instant startedAt = parseTimestamp(parts.getFirst(), line);
        Duration duration = null;
        String program = null;
        String dayName = null;
        Integer week = null;
        Integer dayInWeek = null;

        for (String part : parts.subList(1, parts.size())) {
            int colon = part.indexOf(':');
            if (colon < 0) {
                throw new LiftosaurHistoryParseException("Header field without 'key:' (" + part + ")", line);
            }
            String key = part.substring(0, colon).strip();
            String value = part.substring(colon + 1).strip();
            switch (key) {
                case "program" -> program = unquote(value, line);
                case "dayName" -> dayName = unquote(value, line);
                case "week" -> week = parseInt(value, line);
                case "dayInWeek", "day" -> dayInWeek = parseInt(value, line);
                case "duration" -> duration = Duration.ofSeconds(parseSeconds(value, line));
                default -> { /* unknown metadata: ignore, it can't lose sets */ }
            }
        }
        return new Header(startedAt, duration, program, dayName, week, dayInWeek);
    }

    private static Instant parseTimestamp(String value, String line) {
        try {
            return OffsetDateTime.parse(value, LIVE_TIMESTAMP).toInstant();
        } catch (DateTimeParseException liveFormatFailed) {
            try {
                return OffsetDateTime.parse(value).toInstant();
            } catch (DateTimeParseException e) {
                throw new LiftosaurHistoryParseException("Unrecognised timestamp '" + value + "'", line);
            }
        }
    }

    /** Splits on " / " except inside double quotes (program names can contain " / "). */
    private static List<String> splitOutsideQuotes(String s, String line) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inQuotes && c == '\\' && i + 1 < s.length()) {
                current.append(c).append(s.charAt(++i));
            } else if (c == '"') {
                inQuotes = !inQuotes;
                current.append(c);
            } else if (!inQuotes && s.startsWith(SECTION_SEPARATOR, i)) {
                parts.add(current.toString().strip());
                current.setLength(0);
                i += SECTION_SEPARATOR.length() - 1;
            } else {
                current.append(c);
            }
        }
        if (inQuotes) {
            throw new LiftosaurHistoryParseException("Unterminated quote in header", line);
        }
        parts.add(current.toString().strip());
        return parts;
    }

    private static String unquote(String value, String line) {
        if (value.length() < 2 || !value.startsWith("\"") || !value.endsWith("\"")) {
            throw new LiftosaurHistoryParseException("Expected a quoted value, got '" + value + "'", line);
        }
        return value.substring(1, value.length() - 1).replace("\\\"", "\"").replace("\\\\", "\\");
    }

    // ---------- exercises ----------

    private LiftosaurExercise parseExercise(String line, String note) {
        String[] sections = line.split(SECTION_SEPARATOR, -1);
        String name = sections[0].strip();
        if (name.isEmpty()) {
            throw new LiftosaurHistoryParseException("Exercise without a name", line);
        }

        List<LiftosaurSet> sets = List.of();
        List<LiftosaurSet> warmups = List.of();
        String target = null;

        for (int i = 1; i < sections.length; i++) {
            String section = sections[i].strip();
            if (section.startsWith("warmup:")) {
                warmups = parseSetGroups(section.substring("warmup:".length()), line);
            } else if (section.startsWith("target:")) {
                target = section.substring("target:".length()).strip();
            } else if (i == 1) {
                sets = parseSetGroups(section, line);   // performed sets come first, unprefixed
            } else {
                throw new LiftosaurHistoryParseException("Unknown exercise section '" + section + "'", line);
            }
        }
        return new LiftosaurExercise(name, note, warmups, sets, target);
    }

    /** "1x12 45lb, 2x12 44lb" → three sets. */
    private static List<LiftosaurSet> parseSetGroups(String groups, String line) {
        List<LiftosaurSet> sets = new ArrayList<>();
        for (String group : groups.split(",", -1)) {          // -1: keep a trailing empty group so "3x5 185lb," fails
            String trimmed = group.strip();
            if (trimmed.isEmpty()) {
                throw new LiftosaurHistoryParseException("Empty set group", line);
            }
            expandGroup(trimmed, line, sets);
        }
        return sets;
    }

    /** "3x8|7 27.5lb @8 40s|35s" → 3 identical sets appended to {@code out}. Tokens after NxR may come in any order. */
    private static void expandGroup(String group, String line, List<LiftosaurSet> out) {
        String[] tokens = group.split("\\s+");

        Matcher countReps = SET_COUNT_REPS.matcher(tokens[0]);
        if (!countReps.matches()) {
            throw new LiftosaurHistoryParseException("Unrecognised set '" + group + "'", line);
        }
        int count = Integer.parseInt(countReps.group(1));
        int reps = Integer.parseInt(countReps.group(2));
        Integer repsLeft = countReps.group(3) == null ? null : Integer.parseInt(countReps.group(3));
        boolean amrap = countReps.group(4) != null;

        BigDecimal weightLb = null;
        BigDecimal rpe = null;
        Integer durationS = null;
        Integer durationLeftS = null;
        boolean sawWeight = false;
        boolean sawRpe = false;
        boolean sawHold = false;

        for (int i = 1; i < tokens.length; i++) {
            String token = tokens[i];
            Matcher m;
            if ((m = WEIGHT.matcher(token)).matches() && !sawWeight) {
                sawWeight = true;
                weightLb = toLb(new BigDecimal(m.group(1)), m.group(2));
            } else if ((m = RPE.matcher(token)).matches() && !sawRpe) {
                sawRpe = true;
                rpe = new BigDecimal(m.group(1));
            } else if ((m = HOLD.matcher(token)).matches() && !sawHold) {
                sawHold = true;
                durationS = holdSeconds(m.group(1));
                durationLeftS = holdSeconds(m.group(2));
            } else {
                throw new LiftosaurHistoryParseException("Unrecognised token '" + token + "' in set '" + group + "'", line);
            }
        }

        LiftosaurSet set = new LiftosaurSet(reps, repsLeft, weightLb, durationS, durationLeftS, rpe, amrap);
        for (int i = 0; i < count; i++) {
            out.add(set);
        }
    }

    /** Pounds, 2 decimals: lb input is kept exactly (27.5 → 27.50); kg input is converted (100kg → 220.46). */
    private static BigDecimal toLb(BigDecimal value, String unit) {
        BigDecimal lb = unit.equals("kg") ? value.divide(KG_PER_LB, 10, RoundingMode.HALF_UP) : value;
        return lb.setScale(2, RoundingMode.HALF_UP);
    }

    private static Integer holdSeconds(String token) {
        if (token == null || token.equals("?")) {
            return null;
        }
        return Integer.parseInt(token.substring(0, token.length() - 1));
    }

    // ---------- small helpers ----------

    private static int parseInt(String value, String line) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new LiftosaurHistoryParseException("Expected a number, got '" + value + "'", line);
        }
    }

    private static long parseSeconds(String value, String line) {
        Matcher m = SECONDS.matcher(value);
        if (!m.matches()) {
            throw new LiftosaurHistoryParseException("Expected seconds like '2606s', got '" + value + "'", line);
        }
        return Long.parseLong(m.group(1));
    }

    private static String note(String line) {
        return line.substring(2).strip();
    }

    private static String joinOrNull(List<String> notes) {
        return notes.isEmpty() ? null : String.join("\n", notes);
    }
}
