package dev.minkin.koach.ingest;

public enum Kind {
    METRICS("metrics"),
    WORKOUTS("workouts"),
    HISTORY("history");

    private final String value;

    Kind(String value) {
        this.value = value;
    }

    public String getValue() {
        return value;
    }

    public static Kind fromValue(String input) {
        for (Kind kind : values()) {
            if (kind.value.equalsIgnoreCase(input)) { // Safe even if input is null
                return kind;
            }
        }
        throw new IllegalArgumentException("Unknown value: " + input);
    }
}
