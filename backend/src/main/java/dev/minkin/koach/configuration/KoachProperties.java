package dev.minkin.koach.configuration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

@ConfigurationProperties("koach")
public record KoachProperties(
        String ingestToken,
        String timezone,
        @DefaultValue Liftosaur liftosaur,
        @DefaultValue Imports imports) {

    public record Liftosaur(
            String token,
            @DefaultValue("https://www.liftosaur.com/api/v1") String url,
            @DefaultValue("/history") String workoutHistoryPath,
            @DefaultValue("30") Integer lookbackDays) {}

    public record Imports(
            @DefaultValue("/imports") String dir,
            @DefaultValue AppleHealth appleHealth) {}

    public record AppleHealth(@DefaultValue List<String> excludedSources) {}
}
