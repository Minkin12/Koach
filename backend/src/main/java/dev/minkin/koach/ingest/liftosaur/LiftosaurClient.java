package dev.minkin.koach.ingest.liftosaur;

import dev.minkin.koach.configuration.KoachProperties;
import dev.minkin.koach.ingest.liftosaur.types.HistoryPage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Optional;

@Component
@Slf4j
class LiftosaurClient {

    private final RestClient restClient;
    private final KoachProperties koachProperties;

    LiftosaurClient(RestClient.Builder builder, KoachProperties koachProperties) {
        this.koachProperties = koachProperties;

        HttpClient jdk = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(jdk);
        factory.setReadTimeout(Duration.ofSeconds(30));
        this.restClient = builder
                .baseUrl(koachProperties.liftosaur().url())
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + koachProperties.liftosaur().token())
                .requestFactory(factory)
                .build();
    }

    HistoryPage fetchWorkoutHistory(LocalDate startDate, Long cursor) {
        return restClient.get()
                .uri(b -> b.path(koachProperties.liftosaur().workoutHistoryPath())
                        .queryParamIfPresent("startDate", Optional.ofNullable(startDate))
                        .queryParamIfPresent("cursor", Optional.ofNullable(cursor))
                        .queryParam("limit", 200)
                        .build())
                .retrieve()
                .body(HistoryPage.class);
    }
}
