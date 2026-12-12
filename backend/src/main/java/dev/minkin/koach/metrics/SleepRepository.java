package dev.minkin.koach.metrics;

import dev.minkin.koach.metrics.types.SleepNight;
import dev.minkin.koach.util.Jdbc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Types;

@Repository
class SleepRepository {
    private final JdbcClient db;

    public SleepRepository(JdbcClient db) {
        this.db = db;
    }

    public void insertOrUpdate(SleepNight sleepNight) {
        this.db.sql("""
                        INSERT INTO sleep_night (night,source, sleep_start,
                                                 sleep_end,
                                                 in_bed_start,
                                                 in_bed_end,
                                                 total_h,
                                                 core_h,
                                                 deep_h,
                                                 rem_h,
                                                 awake_h)
                          VALUES (:night,
                                  :source,
                                  :sleepStart,
                                  :sleepEnd,
                                  :inBedStart,
                                  :inBedEnd,
                                  :totalH,
                                  :coreH,
                                  :deepH,
                                  :remH,
                                  :awakeH)
                        
                        ON CONFLICT (night) DO UPDATE
                        SET source = EXCLUDED.source,
                            sleep_start = EXCLUDED.sleep_start,
                            sleep_end = EXCLUDED.sleep_end,
                            in_bed_start = EXCLUDED.in_bed_start,
                            in_bed_end = EXCLUDED.in_bed_end,
                            total_h = EXCLUDED.total_h,
                            core_h = EXCLUDED.core_h,
                            deep_h = EXCLUDED.deep_h,
                            rem_h = EXCLUDED.rem_h,
                            awake_h = EXCLUDED.awake_h
                        """)
                .param("night", sleepNight.night())
                .param("source", sleepNight.source().getValue())
                .param("sleepStart", Jdbc.utc(sleepNight.sleepStart()), Types.TIMESTAMP_WITH_TIMEZONE)   // type needed for nulls
                .param("sleepEnd", Jdbc.utc(sleepNight.sleepEnd()), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("inBedStart", Jdbc.utc(sleepNight.inBedStart()), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("inBedEnd", Jdbc.utc(sleepNight.inBedEnd()), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("totalH", sleepNight.totalH())
                .param("coreH", sleepNight.coreH())
                .param("deepH", sleepNight.deepH())
                .param("remH", sleepNight.remH())
                .param("awakeH", sleepNight.awakeH())
                .update();
    }
}
