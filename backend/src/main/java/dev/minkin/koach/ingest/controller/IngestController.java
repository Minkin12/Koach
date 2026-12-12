package dev.minkin.koach.ingest.controller;

import dev.minkin.koach.ingest.IngestService;
import dev.minkin.koach.ingest.Kind;
import dev.minkin.koach.ingest.ExternalSource;
import dev.minkin.koach.util.Hashing;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;

@RestController
@RequestMapping("api/v1/ingest")
@Slf4j
public class IngestController {

    IngestService ingestService;
    ObjectMapper objectMapper;

    public IngestController(IngestService ingestService, ObjectMapper objectMapper) {
        this.ingestService = ingestService;
        this.objectMapper = objectMapper;
    }

    @PostMapping("/health-auto-export")
    public ResponseEntity<?> ingestHealth(@RequestParam String kind, @RequestBody String healthData) throws IOException {

        Kind parsedKind;
        try {
            parsedKind = Kind.fromValue(kind);
        } catch (IllegalArgumentException e) {
            log.debug("Invalid kind parameter: {}", kind);
            return ResponseEntity.badRequest().body("Invalid kind parameter: " + kind);
        }
        try {
            JsonNode node = objectMapper.readTree(healthData);// validate JSON
            if (node == null) {
                log.debug("Invalid JSON payload: Empty payload");
                return ResponseEntity.badRequest().body("Invalid JSON payload: Empty payload");
            }

            if (!node.path("data").isObject()) {
                log.debug("Invalid JSON payload: Missing 'data' field");
                return ResponseEntity.badRequest().body("Invalid JSON payload: Missing 'data' field");
            }

        } catch (JacksonException e) {
            log.debug("Invalid JSON payload: {}", e.getMessage());
            return ResponseEntity.badRequest().body("Invalid JSON payload: " + e.getMessage());
        }

        String payloadHash = Hashing.sha256Hex(healthData);
        ingestService.store(ExternalSource.HEALTH_AUTO_EXPORT.getValue(), parsedKind.getValue(), healthData, payloadHash);
//        log.debug("Health export received: {}", healthData);


        return ResponseEntity.accepted().build();
    }
}
