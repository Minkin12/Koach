package dev.minkin.koach.ingest.fileImport;

/** The file isn't a recognised export, or there is no importer for its type yet. */
public class UnsupportedImportException extends RuntimeException {

    public UnsupportedImportException(String message) {
        super(message);
    }
}
