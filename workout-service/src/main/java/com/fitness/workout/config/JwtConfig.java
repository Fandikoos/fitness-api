package com.fitness.workout.config;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;

import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;

/**
 * CÓMO se firman y validan los JWT (SecurityConfig decide QUÉ se protege).
 * Mismo patrón que CorsConfig + CorsProperties.
 *
 * RS256 es asimétrico: la clave privada firma y la pública solo valida. Así otros servicios podrán
 * validar tokens con la pública sin poder fabricarlos (ADR-0005).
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
     * Necesita el par completo: un JWK (JSON Web Key) es el formato en el que Nimbus maneja las claves.
     */
    @Bean
    public JwtEncoder jwtEncoder() {
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(rsaKey())));
    }

    /**
     * Valida cada "Bearer" entrante: firma, algoritmo y exp, sin consultar la BD.
     * El resource server lo encuentra por tipo. Solo usa la clave pública.
     *
     * El algoritmo se fija aquí y no se lee de la cabecera del token, que la escribe quien lo envía:
     * evita el ataque de "algorithm confusion" (docs/jwt.md § 5).
     */
    @Bean
    public JwtDecoder jwtDecoder() {
        return NimbusJwtDecoder.withPublicKey(jwtProperties.publicKey())
                .signatureAlgorithm(SignatureAlgorithm.RS256)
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

    // Privado y no @Bean a propósito: así ninguna otra clase puede inyectar la clave privada.
    private RSAKey rsaKey() {
        RSAPublicKey publicKey = jwtProperties.publicKey();
        RSAPrivateKey privateKey = jwtProperties.privateKey();

        // Se comprueba aquí para fallar al arrancar: con una clave corta fallaría el primer login, y
        // con claves de pares distintos el login iría bien pero la API rechazaría todos los tokens.
        if (publicKey.getModulus().bitLength() < 2048) {
            throw new IllegalStateException("Las claves RSA de app.jwt deben tener al menos 2048 bits");
        }
        // Las dos claves de un mismo par comparten el módulo.
        if (!publicKey.getModulus().equals(privateKey.getModulus())) {
            throw new IllegalStateException("app.jwt.private-key y app.jwt.public-key no son del mismo par");
        }
        return new RSAKey.Builder(publicKey).privateKey(privateKey).build();
    }
}
