package dev.minkin.koach.configuration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("koach")
public record KoachProperties(String ingestToken, String timezone) {}
