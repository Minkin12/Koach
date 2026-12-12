package dev.minkin.koach.jobs;

public interface JobLock {
    boolean runExclusive(String name, Runnable task);
}
