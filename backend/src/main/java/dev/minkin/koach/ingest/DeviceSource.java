package dev.minkin.koach.ingest;

/** Where data originated. Declaration order = priority when one source per minute is kept. */
public enum DeviceSource {
    APPLE_WATCH("apple_watch"),
    WITHINGS("withings"),
    IPHONE("iphone"),
    BLUETOOTH("bluetooth"),          // headphones and scales usually
    MYFITNESSPAL("myfitnesspal"),
    CAL_AI("cal_ai"),                // food logging app used May–Sep 2025
    LIFTOSAUR("liftosaur"),
    OTHER("other");

    private final String value;
    DeviceSource(String value) { this.value = value; }
    public String getValue() { return value; }
}
