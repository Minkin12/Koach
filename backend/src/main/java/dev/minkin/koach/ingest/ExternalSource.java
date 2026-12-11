package dev.minkin.koach.ingest;

public enum ExternalSource {
    HEALTH_AUTO_EXPORT("health_auto_export"),
    LIFTOSAUR("liftosaur"),
    WITHINGS("withings");


    private final String value;

    ExternalSource(String value) {
        this.value = value;
    }

    public String getValue() {
        return value;
    }

    public static ExternalSource fromValue(String value) {
        for (ExternalSource externalSource : values()) {
            if (externalSource.value.equals(value)) {
                return externalSource;
            }
        }
        throw new IllegalArgumentException("Unknown source: " + value);
    }
}
