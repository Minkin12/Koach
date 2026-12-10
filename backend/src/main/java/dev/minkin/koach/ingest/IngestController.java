package dev.minkin.koach.ingest;

import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("api/v1/ingest")
@Slf4j
public class IngestController {

    public IngestController() {
    }

    @PostMapping("/health")
    public void ingestHealth(@RequestBody String healthData) {

        log.info("Health export received: {}", healthData);

    }
}
