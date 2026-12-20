package dev.minkin.koach.ingest.hae;

import dev.minkin.koach.ingest.DeviceSource;
import lombok.extern.slf4j.Slf4j;

import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
public final class HaeSources {

    private static final Map<String, DeviceSource> KEYWORDS = new LinkedHashMap<>();
    static {
        KEYWORDS.put("apple watch", DeviceSource.APPLE_WATCH);
        KEYWORDS.put("iphone", DeviceSource.IPHONE);
        KEYWORDS.put("bluetooth", DeviceSource.BLUETOOTH);
        KEYWORDS.put("myfitnesspal", DeviceSource.MYFITNESSPAL);
        KEYWORDS.put("liftosaur", DeviceSource.LIFTOSAUR);
        KEYWORDS.put("withings", DeviceSource.WITHINGS);
        KEYWORDS.put("health mate", DeviceSource.WITHINGS);      // the Withings app's old name
        KEYWORDS.put("cal ai", DeviceSource.CAL_AI);
    }

    private static final Set<String> warned = ConcurrentHashMap.newKeySet();

    private HaeSources() {}

    /** "Matthew’s Apple\u00a0Watch|Matthew’s iPhone (3)" → APPLE_WATCH */
    public static DeviceSource canonical(String raw) {
        if (raw == null || raw.isBlank()) {
            return DeviceSource.OTHER;
        }
        String normalized = Normalizer.normalize(raw, Normalizer.Form.NFKC)   // NBSP → space
                .toLowerCase(Locale.ROOT);

        DeviceSource best = null;
        for (String part : normalized.split("\\|")) {
            DeviceSource match = classify(part.strip());
            if (match != null && (best == null || match.ordinal() < best.ordinal())) {
                best = match;
            }
        }
        if (best == null) {
            if (warned.add(raw)) {
                log.warn("Unknown Health Auto Export source '{}', storing as other", raw);
            }
            return DeviceSource.OTHER;
        }
        return best;
    }

    private static DeviceSource classify(String part) {
        for (var entry : KEYWORDS.entrySet()) {
            if (part.contains(entry.getKey())) {
                return entry.getValue();
            }
        }
        return null;
    }
}
