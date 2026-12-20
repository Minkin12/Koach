package dev.minkin.koach.ingest.fileImport;

/** Another import is pending or running; only one runs at a time. */
public class ImportInProgressException extends RuntimeException {

    public ImportInProgressException() {
        super("Another import is already pending or running");
    }
}
