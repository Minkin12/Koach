package dev.minkin.koach;

import org.junit.jupiter.api.Test;

class KoachApplicationTests extends PostgresIntegrationTest {

    @Test
    void contextLoads() {
        // Boots the whole app against Postgres 18: Flyway migrations, security chains,
        // handler registration and property binding all have to succeed.
    }
}
