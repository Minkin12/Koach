package dev.minkin.koach.metrics;

import org.springframework.stereotype.Service;

@Service
public class SleepWriter {
    private final SleepRepository sleepRepository;

    SleepWriter(SleepRepository sleepRepository) {
        this.sleepRepository = sleepRepository;
    }

    public void upsert(SleepNight sleepNight) {
        sleepRepository.insertOrUpdate(sleepNight);
    }
}
