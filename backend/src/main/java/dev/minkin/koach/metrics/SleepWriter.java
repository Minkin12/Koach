package dev.minkin.koach.metrics;

import dev.minkin.koach.metrics.types.SleepNight;
import org.springframework.stereotype.Service;

@Service
public class SleepWriter {
    private final SleepRepository sleepRepository;

    public SleepWriter(SleepRepository sleepRepository) {
        this.sleepRepository = sleepRepository;
    }

    public void upsert(SleepNight sleepNight) {
        sleepRepository.insertOrUpdate(sleepNight);
    }
}
