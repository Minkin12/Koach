package dev.minkin.koach.ingest.liftosaur;

/** Thrown for any Liftohistory text the parser doesn't understand; fails the raw event so it can be fixed and reprocessed. */
public class LiftosaurHistoryParseException extends RuntimeException {

    public LiftosaurHistoryParseException(String message, String line) {
        super(message + " in line: " + abbreviate(line));
    }

    private static String abbreviate(String line) {
        if (line == null) {
            return "<none>";
        }
        String oneLine = line.strip().replaceAll("\\s+", " ");
        return oneLine.length() <= 160 ? oneLine : oneLine.substring(0, 157) + "...";
    }
}
