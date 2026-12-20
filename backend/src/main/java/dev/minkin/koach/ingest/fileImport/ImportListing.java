package dev.minkin.koach.ingest.fileImport;

/**
 * A file currently in /imports.
 *
 * @param detectedType null if the file isn't a recognised export
 * @param lastImport   the most recent import of a file with this name, or null if never imported
 */
public record ImportListing(String filename, long sizeBytes, ImportType detectedType, ImportFile lastImport) {
}
