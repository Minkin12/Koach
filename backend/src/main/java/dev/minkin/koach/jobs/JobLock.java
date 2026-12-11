package dev.minkin.koach.jobs;

import java.time.Duration;

public interface JobLock {
    boolean runExclusive(String name, Duration maxDuration, Runnable task);
}
