package dev.minkin.koach.ingest.fileImport;

/** What kind of export a file in /imports is. Values match the CHECK on import_file.type. */
public enum ImportType {
    APPLE_HEALTH("apple_health"),
    MFP_CSV("mfp_csv");

    private final String value;

    ImportType(String value) {
        this.value = value;
    }

    public String getValue() {
        return value;
    }

    public static ImportType fromValue(String value) {
        for (ImportType type : values()) {
            if (type.value.equals(value)) {
                return type;
            }
        }
        throw new IllegalArgumentException("Unknown import type: " + value);
    }
}
