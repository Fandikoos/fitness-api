package com.fitness.workout.security;

import com.fitness.workout.config.JwtProperties;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/**
 * Construye y firma el JWT de un usuario ya autenticado (qué claims lleva: docs/jwt.md § 2).
 *
 * Separado de AuthServiceImpl para que el servicio solo orqueste el login. Es @Component y no
 * @Service (sin interfaz + impl) porque es una pieza técnica de seguridad, no lógica de negocio.
 */
@Component
public class JwtTokenProvider {

    private final JwtEncoder jwtEncoder;
    private final JwtProperties jwtProperties;

    public JwtTokenProvider(JwtEncoder jwtEncoder, JwtProperties jwtProperties) {
        this.jwtEncoder = jwtEncoder;
        this.jwtProperties = jwtProperties;
    }

    // Devuelve el Jwt de Spring (no un String) porque trae el token y su exp ya parseados.
    public Jwt generateToken(SecurityUser user) {
        Instant now = Instant.now();

        // El payload va FIRMADO pero NO cifrado: cualquiera puede leerlo. Nada sensible aquí.
        JwtClaimsSet claims = JwtClaimsSet.builder()
                // El id y no el email: el id no cambia nunca.
                .subject(user.getId().toString())
                .claim("email", user.getUsername())
                .claim("displayName", user.getDisplayName())
                // Sin prefijo ROLE_ (lo pone el converter de JwtConfig) y en lista por si hay varios.
                .claim("roles", List.of(user.getRole().name()))
                .issuedAt(now)
                .expiresAt(now.plus(jwtProperties.expiration()))
                .build();

        // Sin indicar HS256, el encoder busca una clave RSA y falla ("Failed to select a JWK signing key").
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();

        return jwtEncoder.encode(JwtEncoderParameters.from(header, claims));
    }
}
