package dev.minkin.koach.ingest.fileImport;

/** Lifecycle of an import_file row. Values match the CHECK on import_file.status. */
public enum ImportStatus {
    PENDING("pending"),
    RUNNING("running"),
    DONE("done"),
    FAILED("failed");

    private final String value;

    ImportStatus(String value) {
        this.value = value;
    }

    public String getValue() {
        return value;
    }

    public static ImportStatus fromValue(String value) {
        for (ImportStatus status : values()) {
            if (status.value.equals(value)) {
                return status;
            }
        }
        throw new IllegalArgumentException("Unknown import status: " + value);
    }
}
