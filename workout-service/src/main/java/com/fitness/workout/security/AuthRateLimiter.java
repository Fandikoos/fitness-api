package com.fitness.workout.security;

import com.fitness.workout.config.AuthProperties;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

/**
 * Cuenta los intentos de cada IP en /auth/** con un token bucket (Bucket4j).
 * Solo decide "¿puede pasar?"; la respuesta HTTP la escribe AuthRateLimitFilter.
 *
 * Los cubos viven en memoria: vale porque solo hay UNA instancia del API. Con varias, cada una
 * tendría su contador y habría que compartirlo (Redis...). Ver docs/spring-security.md § 12.
 */
@Component
public class AuthRateLimiter {

    // Tope de IPs recordadas a la vez: si un atacante rota miles de IPs, la memoria no se dispara
    // (Caffeine descarta las menos usadas).
    private static final long MAX_TRACKED_IPS = 100_000;

    private final Cache<String, Bucket> buckets;
    private final Bandwidth limit;

    public AuthRateLimiter(AuthProperties properties) {
        AuthProperties.RateLimit rateLimit = properties.rateLimit();
        // refillGreedy: las fichas vuelven poco a poco (con 10 por minuto, una cada 6 s), no todas
        // de golpe al final del minuto. Permite equivocarse un par de veces sin esperar.
        this.limit = Bandwidth.builder()
                .capacity(rateLimit.capacity())
                .refillGreedy(rateLimit.capacity(), rateLimit.refillPeriod())
                .build();
        // Un cubo que lleva un refillPeriod sin usarse ya está lleno: es igual que uno nuevo, así que
        // se puede borrar sin cambiar nada. Así el mapa no crece para siempre con cada IP nueva.
        this.buckets = Caffeine.newBuilder()
                .expireAfterAccess(rateLimit.refillPeriod())
                .maximumSize(MAX_TRACKED_IPS)
                .build();
    }

    /**
     * Gasta una ficha del cubo de esa IP.
     *
     * @return vacío si la petición puede pasar; si no, cuánto hay que esperar a la siguiente ficha.
     */
    public Optional<Duration> tryConsume(String clientIp) {
        // get() crea el cubo la primera vez de forma atómica (dos peticiones a la vez no crean dos).
        Bucket bucket = buckets.get(clientIp, ip -> Bucket.builder().addLimit(limit).build());
        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
        if (probe.isConsumed()) {
            return Optional.empty();
        }
        return Optional.of(Duration.ofNanos(probe.getNanosToWaitForRefill()));
    }
}
