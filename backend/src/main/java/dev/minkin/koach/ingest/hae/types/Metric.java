package dev.minkin.koach.ingest.hae.types;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import tools.jackson.databind.JsonNode;

@JsonIgnoreProperties(ignoreUnknown = true)
public record Metric(String name, String units, JsonNode data) {}
