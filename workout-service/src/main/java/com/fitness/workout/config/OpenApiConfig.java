package com.fitness.workout.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Configuración de la documentación OpenAPI (Swagger).
 *
 * springdoc-openapi escanea automáticamente los @RestController y genera la spec,
 * pero este bean permite personalizar los metadatos generales del API (título,
 * descripción, versión) que aparecen en la cabecera de Swagger UI.
 *
 * Acceso una vez arrancado el servicio:
 *   - Swagger UI:  http://localhost:8080/swagger-ui.html
 *   - JSON spec:   http://localhost:8080/v3/api-docs
 *
 * Cómo probar un endpoint protegido desde Swagger UI:
 *   1. POST /auth/login → copiar el accessToken de la respuesta.
 *   2. Botón "Authorize" → pegar SOLO el token (sin "Bearer ", Swagger lo añade).
 *   3. Ya puedes llamar al resto de endpoints; caduca a la hora (app.jwt.expiration).
 */
@Configuration
public class OpenApiConfig {

    // Nombre interno del esquema de seguridad; enlaza la definición (components)
    // con el requisito global (addSecurityItem). Debe ser el mismo en ambos sitios.
    public static final String BEARER_AUTH_SCHEME = "bearerAuth";

    @Bean
    public OpenAPI workoutServiceOpenAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("Workout Service API")
                        .description("Microservicio de gestión de programas, rutinas, ejercicios y sesiones de entrenamiento")
                        .version("1.0.0"))
                // 1) Declara QUÉ tipo de autenticación usa el API: HTTP con esquema "bearer".
                //    Esto hace aparecer el botón "Authorize" en Swagger UI, que ahora pide un
                //    token en vez de email y contraseña.
                //    bearerFormat("JWT") es solo informativo (documenta qué tipo de token es);
                //    Swagger no valida nada, se limita a enviar lo que pegues.
                .components(new Components()
                        .addSecuritySchemes(BEARER_AUTH_SCHEME, new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")))
                // 2) Indica que TODOS los endpoints lo requieren por defecto. Tras pulsar
                //    "Authorize", Swagger UI añade "Authorization: Bearer <token>" a cada
                //    petición. Los endpoints públicos (registro, login) lo anulan con
                //    @SecurityRequirements vacío en AuthController.
                .addSecurityItem(new SecurityRequirement().addList(BEARER_AUTH_SCHEME));
    }
}
