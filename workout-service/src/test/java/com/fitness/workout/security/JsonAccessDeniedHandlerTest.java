package com.fitness.workout.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Test unitario del 403.
 *
 * Hoy ninguna ruta exige un rol, así que no hay forma de provocar un 403 de verdad con MockMvc.
 * Se prueba el handler directamente con una petición y una respuesta simuladas (MockHttpServlet*):
 * es exactamente lo que le pasaría ExceptionTranslationFilter. Cuando llegue la tarjeta
 * "Restringir la escritura del catálogo a administradores" se añadirá el test de integración.
 */
class JsonAccessDeniedHandlerTest {

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final JsonAccessDeniedHandler handler =
            new JsonAccessDeniedHandler(new SecurityErrorResponseWriter(jsonMapper));

    @Test
    void should_write403WithErrorResponse_when_accessIsDenied() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("DELETE", "/api/workout-service/exercise-templates/1");
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.handle(request, response, new AccessDeniedException("Access Denied"));

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentType()).startsWith("application/json");

        JsonNode body = jsonMapper.readTree(response.getContentAsString());
        assertThat(body.get("status").asInt()).isEqualTo(403);
        assertThat(body.get("error").asString()).isEqualTo("Forbidden");
        assertThat(body.get("message").asString()).isEqualTo("No tienes permisos para realizar esta operación");
        assertThat(body.get("path").asString()).isEqualTo("/api/workout-service/exercise-templates/1");
        // errors es null en errores genéricos y @JsonInclude(NON_NULL) lo omite.
        assertThat(body.has("errors")).isFalse();
    }
}
