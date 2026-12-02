package com.fitness.workout.security;

import com.fitness.workout.dto.ErrorResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

/**
 * Escribe un ErrorResponse desde un filtro de seguridad.
 *
 * Hace falta porque los 401/403 se deciden ANTES del DispatcherServlet y el
 * GlobalExceptionHandler nunca los ve (docs/spring-security.md § 4). Aquí no hay
 * ResponseEntity: status, Content-Type y JSON se escriben a mano.
 */
@Component
public class SecurityErrorResponseWriter {

    // El mismo JsonMapper (Jackson 3) que usa Spring MVC: así el JSON sale idéntico al de un 404.
    private final JsonMapper jsonMapper;

    public SecurityErrorResponseWriter(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
    }

    public void write(HttpServletRequest request, HttpServletResponse response,
                      HttpStatus status, String message) throws IOException {
        ErrorResponse body = new ErrorResponse(
                status.value(),
                status.getReasonPhrase(),
                message,
                null,
                Instant.now(),
                request.getRequestURI()
        );

        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        // Sin esto los acentos ("autenticación") podrían llegar rotos.
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        jsonMapper.writeValue(response.getOutputStream(), body);
    }
}
