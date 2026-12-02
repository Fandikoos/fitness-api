package com.fitness.workout.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * Propiedades "app.jwt.*" (ver docs/jwt.md § 4).
 *
 * @param secret     clave HMAC en Base64, SIEMPRE desde la variable de entorno JWT_SECRET:
 *                   con ella se pueden fabricar tokens de cualquier usuario.
 * @param expiration vida del token ("1h", "15m"...). Corta porque un JWT no se puede revocar.
 *
 * @Validated: si falta alguna propiedad, la app no arranca (fail fast) en vez de fallar en el login.
 */
@Validated
@ConfigurationProperties(prefix = "app.jwt")
public record JwtProperties(
        @NotBlank String secret,
        @NotNull Duration expiration
) {
}
