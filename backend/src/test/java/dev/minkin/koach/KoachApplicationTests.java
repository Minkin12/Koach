package dev.minkin.koach;

import dev.minkin.koach.ingest.DeviceSource;
import dev.minkin.koach.ingest.hae.HaeSources;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class KoachApplicationTests {

    @Test
    void contextLoads() {
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            "Matthew’s Apple\u00a0Watch; APPLE_WATCH",
            "Matthew’s Apple Watch|Matthew’s iPhone (3); APPLE_WATCH",
            "Matthew’s iPhone (3); IPHONE",
            "Bluetooth Device; BLUETOOTH",
            "Bluetooth Device | Matthew’s Apple Watch; APPLE_WATCH",
            "MyFitnessPal; MYFITNESSPAL",
            "Some New Scale; OTHER"
    })
    void mapsSources(String raw, DeviceSource expected) {
        assertEquals(expected, HaeSources.canonical(raw));
    }

}
