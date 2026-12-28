package com.fitness.workout.config;

import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;

/**
 * Propiedades "app.jwt.*" (ver docs/jwt.md § 4).
 *
 * @param privateKey firma los tokens. Solo la tiene workout-service: con ella se pueden
 *                   fabricar tokens de cualquier usuario.
 * @param publicKey  solo valida, así que se puede compartir con otros servicios (ADR-0005).
 * @param expiration vida del token ("1h", "15m"...). Corta porque un JWT no se puede revocar.
 *
 * Las propiedades son rutas ("file:..."): Spring Security lee el PEM y lo convierte en la clave
 * (RsaKeyConverters). Una clave mal formada también impide arrancar.
 *
 * @Validated: si falta alguna propiedad, la app no arranca (fail fast) en vez de fallar en el login.
 */
@Validated
@ConfigurationProperties(prefix = "app.jwt")
public record JwtProperties(
        @NotNull RSAPrivateKey privateKey,
        @NotNull RSAPublicKey publicKey,
        @NotNull Duration expiration
) {
}
