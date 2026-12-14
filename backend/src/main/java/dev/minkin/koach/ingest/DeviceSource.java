package dev.minkin.koach.ingest;

public enum DeviceSource {
    APPLE_WATCH("apple_watch"),
    WITHINGS("withings"),
    IPHONE("iphone"),
    BLUETOOTH("bluetooth"),          // headphones and scales usually
    MYFITNESSPAL("myfitnesspal"),
    LIFTOSAUR("liftosaur"),
    OTHER("other");

    private final String value;
    DeviceSource(String value) { this.value = value; }
    public String getValue() { return value; }
}
