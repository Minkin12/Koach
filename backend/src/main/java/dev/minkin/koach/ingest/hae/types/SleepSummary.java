package dev.minkin.koach.ingest.hae.types;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record SleepSummary(
        String date,
        String source,
        String sleepStart, String sleepEnd,
        String inBedStart, String inBedEnd,
        Double totalSleep, Double core, Double deep, Double rem, Double awake,
        Double asleep, Double inBed) {}
