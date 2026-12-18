package com.fitness.workout.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * Propiedades "app.auth.*": protección del registro y el login frente a abusos
 * (docs/spring-security.md § 12).
 *
 * @param inviteCode código que exige el registro. En prod, SIEMPRE desde la variable INVITE_CODE.
 * @param rateLimit  límite de peticiones por IP en /auth/**.
 *
 * @Validated: si falta alguna propiedad, la app no arranca (fail fast), igual que JwtProperties.
 */
@Validated
@ConfigurationProperties(prefix = "app.auth")
public record AuthProperties(
        @NotBlank String inviteCode,
        // @Valid: sin él no se validan las anotaciones del record anidado.
        @Valid @NotNull RateLimit rateLimit
) {

    /**
     * Token bucket: un cubo de {@code capacity} fichas que se rellena entero cada {@code refillPeriod}.
     *
     * @param capacity     intentos seguidos permitidos (la ráfaga máxima).
     * @param refillPeriod tiempo en rellenar el cubo vacío ("1m" → 10 por minuto con capacity=10).
     */
    public record RateLimit(
            @Positive int capacity,
            @NotNull Duration refillPeriod
    ) {
    }
}
