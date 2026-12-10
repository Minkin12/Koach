package dev.minkin.koach.health;


import dev.minkin.koach.ingest.RawEventHandler;
import dev.minkin.koach.health.repository.types.RawEvent;
import org.springframework.stereotype.Component;

@Component
public class HealthEventHandler implements RawEventHandler {

    @Override
    public String source() {
        return "health_auto_export";
    }

    @Override
    public void handle(RawEvent rawEvent) {

    }
}
