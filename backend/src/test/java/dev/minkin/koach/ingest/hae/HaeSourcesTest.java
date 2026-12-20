package dev.minkin.koach.ingest.hae;

import dev.minkin.koach.ingest.DeviceSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class HaeSourcesTest {

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            "Matthew’s Apple Watch; APPLE_WATCH",                       // non-breaking space
            "Matthew’s Apple Watch|Matthew’s iPhone (3); APPLE_WATCH",       // combined, watch wins
            "Matthew’s iPhone (3)|Matthew’s Apple Watch; APPLE_WATCH",       // order in the string doesn't matter
            "Matthew’s iPhone (3); IPHONE",
            "Bluetooth Device; BLUETOOTH",
            "Bluetooth Device | Matthew’s Apple Watch; APPLE_WATCH",         // spaces around the pipe
            "MyFitnessPal; MYFITNESSPAL",
            "MYFITNESSPAL; MYFITNESSPAL",                                    // case-insensitive
            "Liftosaur; LIFTOSAUR",
            "Withings; WITHINGS",
            "Health Mate; WITHINGS",                                         // the Withings app's old name
            "Cal AI; CAL_AI",
            "Health; OTHER",                                                 // manual entries in the Health app
            "Some New Scale; OTHER"
    })
    void mapsRawNamesToCanonicalSources(String raw, DeviceSource expected) {
        assertThat(HaeSources.canonical(raw)).isEqualTo(expected);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void blankSourceIsOther(String raw) {
        assertThat(HaeSources.canonical(raw)).isEqualTo(DeviceSource.OTHER);
    }
}
