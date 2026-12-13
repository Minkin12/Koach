package dev.minkin.koach.ingest.liftosaur;

import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The captured Liftosaur history fixture ({@code src/test/resources/liftosaur/history.json}):
 * 40 real records, newest first, exactly as the API returned them.
 */
final class CapturedHistory {

    record Record(long id, String text) {}

    private static List<Record> records;

    private CapturedHistory() {}

    static synchronized List<Record> records() {
        if (records == null) {
            records = load();
        }
        return records;
    }

    /** Record text by position in the fixture (0 = newest, Dec 11). */
    static String text(int index) {
        return records().get(index).text();
    }

    private static List<Record> load() {
        try {
            String json = new ClassPathResource("liftosaur/history.json").getContentAsString(StandardCharsets.UTF_8);
            List<Record> loaded = new ArrayList<>();
            for (JsonNode node : JsonMapper.builder().build().readTree(json).path("data").path("records")) {
                loaded.add(new Record(node.path("id").asLong(), node.path("text").asString()));
            }
            return List.copyOf(loaded);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
