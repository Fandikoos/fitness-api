package com.fitness.workout.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 403 con nuestro ErrorResponse: el usuario está autenticado pero no tiene el rol necesario
 * (401 = "no sé quién eres", 403 = "sé quién eres, pero no puedes").
 *
 * Cubre los 403 que nacen en los FILTROS. Los de @PreAuthorize se lanzan dentro del controller y
 * los responde GlobalExceptionHandler con este mismo mensaje (docs/spring-security.md § 11).
 */
@Component
public class JsonAccessDeniedHandler implements AccessDeniedHandler {

    // Compartido con GlobalExceptionHandler: el cliente recibe el mismo 403 venga de donde venga.
    public static final String FORBIDDEN_MESSAGE = "No tienes permisos para realizar esta operación";

    private final SecurityErrorResponseWriter errorWriter;

    public JsonAccessDeniedHandler(SecurityErrorResponseWriter errorWriter) {
        this.errorWriter = errorWriter;
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       AccessDeniedException accessDeniedException) throws IOException {
        errorWriter.write(request, response, HttpStatus.FORBIDDEN, FORBIDDEN_MESSAGE);
    }
}
