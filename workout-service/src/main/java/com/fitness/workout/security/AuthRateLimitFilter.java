package com.fitness.workout.security;

import com.fitness.workout.config.ApiConfig;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.Optional;

/**
 * Límite de intentos por IP en /auth/** (login y registro): al pasarse, 429 Too Many Requests
 * con la cabecera Retry-After y nuestro ErrorResponse.
 *
 * Va dentro de la SecurityFilterChain (SecurityConfig), al principio: corta la petición antes de
 * llegar al controller, así un ataque no gasta CPU en BCrypt. Ver docs/spring-security.md § 12.
 *
 * No es un @Component a propósito: Spring Boot registra todo bean Filter también como filtro del
 * servlet, y se ejecutaría fuera de la cadena de seguridad. Lo crea SecurityConfig con new.
 */
@Slf4j
public class AuthRateLimitFilter extends OncePerRequestFilter {

    private static final String AUTH_PATH_PREFIX = ApiConfig.API_BASE_URL + "auth/";

    private final AuthRateLimiter rateLimiter;
    private final SecurityErrorResponseWriter errorWriter;

    public AuthRateLimitFilter(AuthRateLimiter rateLimiter, SecurityErrorResponseWriter errorWriter) {
        this.rateLimiter = rateLimiter;
        this.errorWriter = errorWriter;
    }

    // Solo /auth/**. El preflight OPTIONS de CORS no cuenta: no es un intento de login.
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith(AUTH_PATH_PREFIX)
                || HttpMethod.OPTIONS.matches(request.getMethod());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        // Detrás de Caddy, getRemoteAddr() ya es la IP real del cliente (sale de X-Forwarded-For gracias
        // a server.forward-headers-strategy=native). Sin eso sería siempre la de Caddy y limitaríamos
        // a todo el mundo a la vez.
        String clientIp = request.getRemoteAddr();
        Optional<Duration> waitTime = rateLimiter.tryConsume(clientIp);

        if (waitTime.isEmpty()) {
            filterChain.doFilter(request, response);
            return;
        }

        // Redondeo hacia arriba: con "Retry-After: 0" el cliente reintentaría al instante y volvería a fallar.
        long retryAfterSeconds = Math.max(1, (waitTime.get().toMillis() + 999) / 1000);
        log.warn("Límite de intentos superado en {} desde la IP {}", request.getRequestURI(), clientIp);

        // Retry-After (RFC 9110): segundos que hay que esperar. Se pone ANTES de escribir el cuerpo.
        response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds));
        errorWriter.write(request, response, HttpStatus.TOO_MANY_REQUESTS,
                "Demasiados intentos. Vuelve a intentarlo en %d segundos".formatted(retryAfterSeconds));
    }
}
