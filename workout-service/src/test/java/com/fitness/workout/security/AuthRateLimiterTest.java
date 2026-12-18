package com.fitness.workout.security;

import com.fitness.workout.config.AuthProperties;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests unitarios del token bucket por IP (sin Spring ni HTTP). La respuesta 429 y el cableado
 * en la cadena de filtros se prueban en SecurityIntegrationTest.
 */
class AuthRateLimiterTest {

    private final AuthRateLimiter rateLimiter = new AuthRateLimiter(
            new AuthProperties("codigo", new AuthProperties.RateLimit(3, Duration.ofMinutes(1))));

    @Test
    void should_allowUpToCapacity_when_attemptsAreConsecutive() {
        for (int i = 0; i < 3; i++) {
            assertThat(rateLimiter.tryConsume("203.0.113.1")).isEmpty();
        }
    }

    @Test
    void should_returnWaitTime_when_capacityIsExhausted() {
        for (int i = 0; i < 3; i++) {
            rateLimiter.tryConsume("203.0.113.1");
        }

        Optional<Duration> waitTime = rateLimiter.tryConsume("203.0.113.1");

        // 3 fichas por minuto con recarga gradual → una ficha cada 20 s como mucho.
        assertThat(waitTime).isPresent();
        assertThat(waitTime.get()).isPositive().isLessThanOrEqualTo(Duration.ofSeconds(20));
    }

    @Test
    void should_keepSeparateBuckets_when_ipsAreDifferent() {
        for (int i = 0; i < 3; i++) {
            rateLimiter.tryConsume("203.0.113.1");
        }

        // Que una IP agote su cubo no afecta a otra: por eso importa usar la IP real y no la de Caddy.
        assertThat(rateLimiter.tryConsume("198.51.100.7")).isEmpty();
    }
}
