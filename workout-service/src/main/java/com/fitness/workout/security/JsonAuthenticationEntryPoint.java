package com.fitness.workout.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 401 con nuestro ErrorResponse cuando una ruta protegida llega sin token o con uno inválido.
 * Cuándo lo llama Spring (dos caminos): docs/spring-security.md § 4.
 */
@Component
public class JsonAuthenticationEntryPoint implements AuthenticationEntryPoint {

    // Se reutiliza el entry point estándar SOLO para la cabecera "WWW-Authenticate: Bearer"
    // que pide el RFC 6750. No abre ventanas en el navegador (eso solo pasa con Basic).
    private final BearerTokenAuthenticationEntryPoint bearerEntryPoint = new BearerTokenAuthenticationEntryPoint();

    private final SecurityErrorResponseWriter errorWriter;

    public JsonAuthenticationEntryPoint(SecurityErrorResponseWriter errorWriter) {
        this.errorWriter = errorWriter;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException authException) throws IOException {
        bearerEntryPoint.commence(request, response, authException);

        // Distinguirlos ayuda al front (token malo → volver al login) y no da pistas a un atacante.
        String message = authException instanceof OAuth2AuthenticationException
                ? "El token no es válido o ha caducado"
                : "Se requiere autenticación";

        errorWriter.write(request, response, HttpStatus.UNAUTHORIZED, message);
    }
}
