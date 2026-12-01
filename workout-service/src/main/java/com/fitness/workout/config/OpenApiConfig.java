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
 */
@Configuration
public class OpenApiConfig {

    // Nombre interno del esquema de seguridad; enlaza la definición (components)
    // con el requisito global (addSecurityItem). Debe ser el mismo en ambos sitios.
    public static final String BASIC_AUTH_SCHEME = "basicAuth";

    @Bean
    public OpenAPI workoutServiceOpenAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("Workout Service API")
                        .description("Microservicio de gestión de programas, rutinas, ejercicios y sesiones de entrenamiento")
                        .version("1.0.0"))
                // 1) Declara QUÉ tipo de autenticación usa el API: HTTP Basic.
                //    Esto hace aparecer el botón "Authorize" en Swagger UI, donde se
                //    introducen email y contraseña.
                .components(new Components()
                        .addSecuritySchemes(BASIC_AUTH_SCHEME, new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("basic")))
                // 2) Indica que TODOS los endpoints lo requieren por defecto. Swagger UI
                //    añade entonces la cabecera Authorization a cada petición tras pulsar
                //    "Authorize". Los endpoints públicos lo anulan con @SecurityRequirements.
                .addSecurityItem(new SecurityRequirement().addList(BASIC_AUTH_SCHEME));
    }
}
