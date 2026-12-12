package dev.minkin.koach.ingest.controller;

import dev.minkin.koach.configuration.KoachProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
public class IngestSecurityConfig {
    @Bean
    @Order(1)
    SecurityFilterChain ingestChain(HttpSecurity http, KoachProperties props) throws Exception {
        http
                .securityMatcher("/api/v1/ingest/**")
                .authorizeHttpRequests(auth -> auth.anyRequest().hasRole("INGEST"))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .exceptionHandling(e -> e.authenticationEntryPoint(
                        new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .addFilterBefore(new IngestTokenFilter(props.ingestToken()),
                        UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }
}
