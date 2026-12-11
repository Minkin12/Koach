package dev.minkin.koach.ingest.hae.types;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record Quantity(Double qty, String units) {}
