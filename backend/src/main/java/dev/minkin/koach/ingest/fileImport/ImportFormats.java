package dev.minkin.koach.ingest.fileImport;

import lombok.extern.slf4j.Slf4j;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import javax.xml.stream.XMLInputFactory;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Recognises exports by their content, not their name. */
@Slf4j
final class ImportFormats {

    private ImportFormats() {}

    static Optional<ImportType> detect(Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        try {
            if (name.endsWith(".zip")) {
                try (ZipFile zip = new ZipFile(file.toFile())) {
                    return appleHealthXml(zip).map(e -> ImportType.APPLE_HEALTH);
                }
            }
            if (name.endsWith(".csv")) {
                try (BufferedReader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                    String header = Optional.ofNullable(in.readLine()).orElse("");
                    // TODO step 6: confirm against a real MyFitnessPal export's header row
                    return header.contains("Meal") && header.contains("Calories")
                            ? Optional.of(ImportType.MFP_CSV)
                            : Optional.empty();
                }
            }
        } catch (IOException e) {
            log.warn("Could not inspect {}: {}", file.getFileName(), e.getMessage());
        }
        return Optional.empty();
    }

    /**
     * The export.xml inside an Apple Health export zip. Usually "apple_health_export/export.xml";
     * matched by file name so a renamed top-level folder still works. Ignores export_cda.xml.
     */
    static Optional<ZipEntry> appleHealthXml(ZipFile zip) {
        return zip.stream()
                .<ZipEntry>map(e -> e)
                .filter(e -> !e.isDirectory())
                .filter(e -> e.getName().equals("export.xml") || e.getName().endsWith("/export.xml"))
                .findFirst();
    }

    /**
     * StAX factory for Apple Health's export.xml.
     *
     * DTD processing and external entities are off (export.xml starts with a large inline DTD we don't
     * need, and nothing is ever fetched from outside the file). The JDK's entity size limits are lifted:
     * since Java 24 the default caps (100,000 characters) count the escaped characters in Apple's
     * device="&lt;&lt;HKDevice…&gt;&gt;" attributes across the whole document, so real exports fail
     * after a few thousand records. With DTDs and external entities disabled those limits protect nothing.
     */
    static XMLInputFactory xmlInputFactory() {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        for (String limit : new String[]{
                "jdk.xml.maxGeneralEntitySizeLimit",
                "jdk.xml.totalEntitySizeLimit",
                "jdk.xml.entityExpansionLimit"}) {
            factory.setProperty(limit, 0);                 // 0 = no limit
        }
        return factory;
    }
}
