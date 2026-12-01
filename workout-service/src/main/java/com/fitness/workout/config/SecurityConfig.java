package com.fitness.workout.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;

/**
 * Configuración central de Spring Security.
 *
 * @EnableWebSecurity activa la configuración web de Spring Security y nos permite
 * definir nuestra propia SecurityFilterChain. Al declararla como @Bean, Spring Boot
 * deja de aplicar la cadena por defecto (que protegía todo y activaba el form login).
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    // Rutas que no requieren autenticación. Se definen aparte para que se lea
    // de un vistazo qué está abierto al público.
    private static final String[] PUBLIC_PATHS = {
            // Registro: si exigiera login, nadie podría registrarse.
            ApiConfig.API_BASE_URL + "auth/**",
            // Documentación OpenAPI y Swagger UI.
            "/swagger-ui.html",
            "/swagger-ui/**",
            "/v3/api-docs/**",
            // Health check (lo usan Docker o un balanceador para saber si el servicio está vivo).
            "/actuator/health",
            // Cuando algo falla sin pasar por GlobalExceptionHandler, Spring reenvía la petición
            // internamente a /error. Si /error estuviera protegido, el cliente vería un 401
            // en vez del error real, y eso confunde mucho al depurar.
            "/error"
    };

    /**
     * La cadena de filtros que atraviesa cada petición antes de llegar al controller.
     *
     * Petición → CorsFilter → BasicAuthenticationFilter → AuthorizationFilter → Controller
     */
    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http
                // Activa el CorsFilter dentro de la cadena de seguridad. Usa el bean
                // CorsConfigurationSource definido en CorsConfig. Va ANTES de la autenticación,
                // así el preflight OPTIONS (que el navegador envía sin credenciales) no recibe un 401.
                .cors(Customizer.withDefaults())

                // CSRF explota credenciales que el navegador adjunta SOLO (cookies, o credenciales
                // Basic que el usuario escribió en la ventana nativa del navegador). Aquí ninguna
                // de las dos existe: no hay cookies (STATELESS) y el 401 no lleva WWW-Authenticate
                // (ver httpBasic más abajo), así que el navegador nunca muestra su ventana ni
                // guarda credenciales. La cabecera Authorization solo la pone el frontend a mano,
                // y una web maliciosa no puede hacer eso. Si algún día el token se guarda en una
                // cookie, hay que volver a activarlo.
                // CodeQL marca este disable() siempre (java/spring-disabled-csrf-protection):
                // es un falso positivo revisado y descartado en GitHub con esta justificación.
                .csrf(AbstractHttpConfigurer::disable)

                // STATELESS: no se crea HttpSession ni cookie JSESSIONID. Cada petición se
                // autentica por sí sola con su cabecera. Es lo propio de una API REST y lo que
                // necesitaremos con JWT.
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))

                // Reglas de autorización. Se evalúan en orden y gana la primera que encaja,
                // por eso anyRequest() va siempre al final.
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(PUBLIC_PATHS).permitAll()
                        // Todo lo demás exige estar autenticado (sin importar el rol, de momento).
                        .anyRequest().authenticated())

                // Activa el BasicAuthenticationFilter: lee "Authorization: Basic base64(email:pass)"
                // y delega en DaoAuthenticationProvider → UserDetailsServiceImpl + PasswordEncoder.
                //
                // AuthenticationEntryPoint = quién escribe la respuesta cuando hay que autenticarse.
                // El de por defecto (BasicAuthenticationEntryPoint) añade "WWW-Authenticate: Basic",
                // y esa cabecera hace que el navegador muestre su ventana de login y luego REENVÍE
                // esas credenciales solo en cada petición (como una cookie → riesgo de CSRF).
                // HttpStatusEntryPoint responde un 401 "pelado", sin esa cabecera: el navegador
                // no interviene y solo el frontend (Angular, Swagger) envía las credenciales.
                // Este entry point se usa en los dos caminos del 401: credenciales incorrectas
                // (dentro del propio filtro) y petición sin credenciales (ExceptionTranslationFilter).
                .httpBasic(basic -> basic
                        .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .build();
    }

    /**
     * Encoder de contraseñas usado en el registro (encode) y en el login (matches).
     *
     * DelegatingPasswordEncoder guarda el algoritmo como prefijo del hash
     * ("{bcrypt}$2a$10$..."). Al comprobar, lee el prefijo y delega en el encoder
     * correspondiente. Así se puede cambiar el algoritmo por defecto en el futuro
     * (ej. a Argon2) sin invalidar los hashes ya guardados.
     *
     * Al exponerlo como @Bean, Spring Security lo detecta y lo usa automáticamente
     * para verificar las credenciales de HTTP Basic, y además podemos inyectarlo
     * en AuthServiceImpl para hashear en el registro: un único encoder para ambos.
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }
}
