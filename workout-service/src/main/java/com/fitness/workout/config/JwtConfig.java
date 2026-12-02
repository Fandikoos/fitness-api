package com.fitness.workout.config;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.util.Base64;

/**
 * CÓMO se firman y validan los JWT (SecurityConfig decide QUÉ se protege).
 * Mismo patrón que CorsConfig + CorsProperties.
 *
 * HS256 es simétrico: la MISMA clave (JWT_SECRET) firma y valida. Pasar a RS256 (p. ej. si el
 * API Gateway tuviera que validar sin poder emitir) solo tocaría esta clase.
 *
 * Guía completa: docs/jwt.md (§ 5 encoder/decoder, § 8 roles).
 */
@Configuration
@EnableConfigurationProperties(JwtProperties.class)
public class JwtConfig {

    private final JwtProperties jwtProperties;

    public JwtConfig(JwtProperties jwtProperties) {
        this.jwtProperties = jwtProperties;
    }

    /**
     * Firma los tokens en el login (lo usa JwtTokenProvider).
     * OJO: al emitir hay que poner JwsHeader.with(MacAlgorithm.HS256); si no, el encoder busca
     * una clave RSA y falla con "Failed to select a JWK signing key".
     */
    @Bean
    public JwtEncoder jwtEncoder() {
        return new NimbusJwtEncoder(new ImmutableSecret<>(jwtSecretKey()));
    }

    /**
     * Valida cada "Bearer" entrante: firma, algoritmo y exp, sin consultar la BD.
     * El resource server lo encuentra por tipo.
     */
    @Bean
    public JwtDecoder jwtDecoder() {
        return NimbusJwtDecoder.withSecretKey(jwtSecretKey())
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
    }

    /**
     * Token validado → usuario autenticado. Por defecto Spring lee el claim "scope" (SCOPE_xxx);
     * nosotros usamos "roles" y el prefijo ROLE_ para que funcione hasRole("ADMIN").
     * authentication.getName() será el claim "sub" (el id del usuario).
     */
    @Bean
    public JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter authoritiesConverter = new JwtGrantedAuthoritiesConverter();
        authoritiesConverter.setAuthoritiesClaimName("roles");
        authoritiesConverter.setAuthorityPrefix("ROLE_");

        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authoritiesConverter);
        return converter;
    }

    // Privado y no @Bean a propósito: así ninguna otra clase puede inyectar la clave.
    // Base64 porque el secreto deben ser bytes aleatorios (openssl rand), no una frase.
    private SecretKey jwtSecretKey() {
        byte[] keyBytes = Base64.getDecoder().decode(jwtProperties.secret());
        // HS256 exige >= 256 bits. Se comprueba aquí para fallar al arrancar con un mensaje claro.
        if (keyBytes.length < 32) {
            throw new IllegalStateException(
                    "app.jwt.secret debe tener al menos 256 bits (32 bytes). Genera uno con: openssl rand -base64 32");
        }
        return new SecretKeySpec(keyBytes, "HmacSHA256");
    }
}
