package dev.minkin.koach.configuration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("koach")
public record KoachProperties(
        String ingestToken,
        String timezone,
        @DefaultValue Liftosaur liftosaur) {

    public record Liftosaur(
            String token,
            @DefaultValue("https://www.liftosaur.com/api/v1") String url,
            @DefaultValue("/history") String workoutHistoryPath,
            @DefaultValue("30") Integer lookbackDays) {}
}