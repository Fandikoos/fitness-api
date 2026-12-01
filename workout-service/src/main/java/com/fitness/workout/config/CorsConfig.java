package com.fitness.workout.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

/**
 * Configuración CORS de la API.
 *
 * Antes era un WebMvcConfigurer, que aplica CORS en el DispatcherServlet, es decir,
 * DESPUÉS de la cadena de Spring Security. Ahora es un bean CorsConfigurationSource:
 * SecurityConfig lo recoge con .cors(Customizer.withDefaults()) y lo aplica en el
 * CorsFilter, al principio de la cadena. Así la configuración vive en un solo sitio y el
 * preflight OPTIONS se responde antes de exigir credenciales.
 *
 * @EnableConfigurationProperties registra CorsProperties en el contexto de Spring.
 * Sin esto, el record anotado con @ConfigurationProperties no se instanciaría y
 * no podríamos inyectarlo aquí.
 */
@Configuration
@EnableConfigurationProperties(CorsProperties.class)
public class CorsConfig {

    // Spring inyecta CorsProperties con el valor de "app.cors.allowed-origins"
    // del perfil activo (dev = localhost:4200 / prod = variable de entorno CORS_ORIGIN).
    private final CorsProperties corsProperties;

    public CorsConfig(CorsProperties corsProperties) {
        this.corsProperties = corsProperties;
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        // El origen no está hardcodeado: viene del perfil activo.
        config.setAllowedOrigins(List.of(corsProperties.allowedOrigins()));
        // Métodos HTTP que el frontend puede usar (OPTIONS es el del preflight).
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        // Permite cualquier header en las peticiones (incluido Authorization).
        config.setAllowedHeaders(List.of("*"));
        // Ya NO se activa allowCredentials: solo hace falta cuando el navegador debe enviar
        // cookies entre dominios. Las credenciales van en la cabecera Authorization, que
        // el frontend añade explícitamente.

        // "/**" = aplica esta configuración a todas las rutas del API.
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
