package com.fitness.workout.config;

import com.fitness.workout.security.AuthRateLimitFilter;
import com.fitness.workout.security.AuthRateLimiter;
import com.fitness.workout.security.JsonAccessDeniedHandler;
import com.fitness.workout.security.JsonAuthenticationEntryPoint;
import com.fitness.workout.security.SecurityErrorResponseWriter;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Configuración central de Spring Security: QUÉ rutas se protegen y con qué filtros.
 * El CÓMO de los tokens (firma, validación, roles) está en JwtConfig.
 *
 * @EnableWebSecurity + nuestra SecurityFilterChain como @Bean sustituyen a la cadena por
 * defecto de Spring Boot (que protegía todo con form login).
 *
 * Guía completa: docs/spring-security.md (§ 3 la cadena, § 4 errores 401/403, § 11 roles).
 */
@Configuration
@EnableWebSecurity
// Activa @PreAuthorize. Reparto: esta cadena solo decide público vs autenticado; las reglas de ROL
// van en cada endpoint, pegadas al código que protegen (docs/spring-security.md § 11).
@EnableMethodSecurity
// AuthProperties (app.auth.*): código de invitación y límite de intentos en /auth/**.
@EnableConfigurationProperties(AuthProperties.class)
public class SecurityConfig {

    private static final String[] PUBLIC_PATHS = {
            // Registro y login: sin ellos nadie podría conseguir un token.
            ApiConfig.API_BASE_URL + "auth/**",
            "/swagger-ui.html",
            "/swagger-ui/**",
            "/v3/api-docs/**",
            "/actuator/health",
            // Spring reenvía aquí los errores no controlados; protegido, un 401 taparía el error real.
            "/error"
    };

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   JsonAuthenticationEntryPoint authenticationEntryPoint,
                                                   JsonAccessDeniedHandler accessDeniedHandler,
                                                   AuthRateLimiter authRateLimiter,
                                                   SecurityErrorResponseWriter errorWriter) throws Exception {
        return http
                // CorsFilter al principio: el preflight OPTIONS llega sin token y no debe recibir un 401.
                .cors(Customizer.withDefaults())

                // Límite de intentos por IP en /auth/** (429). Antes que la validación del JWT y que el
                // controller: un ataque se corta sin gastar CPU en BCrypt. Ver docs/spring-security.md § 12.
                .addFilterBefore(new AuthRateLimitFilter(authRateLimiter, errorWriter),
                        BearerTokenAuthenticationFilter.class)

                // CSRF solo explota credenciales que el navegador adjunta solo (cookies o HTTP Basic).
                // Aquí no hay ninguna: STATELESS y el JWT va en "Authorization: Bearer", que solo pone
                // el frontend a mano. Si el token pasa algún día a una cookie, hay que reactivarlo.
                // CodeQL (java/spring-disabled-csrf-protection) lo marca siempre: falso positivo
                // revisado y descartado en GitHub. Detalle: docs/spring-security.md § 1.
                .csrf(AbstractHttpConfigurer::disable)

                // Sin HttpSession ni JSESSIONID: cada petición se autentica con su propio JWT.
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))

                // Gana la primera regla que encaja, por eso anyRequest() va al final.
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(PUBLIC_PATHS).permitAll()
                        .anyRequest().authenticated())

                // Valida "Authorization: Bearer <jwt>" con los beans de JwtConfig (decoder + converter).
                // Este entry point cubre el 401 de token inválido (firma, caducado, mal formado).
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(Customizer.withDefaults())
                        .authenticationEntryPoint(authenticationEntryPoint))

                // Este cubre el 401 sin token y el 403 sin rol. Hay que configurar el entry point en los
                // dos sitios porque son dos caminos distintos: docs/spring-security.md § 4.
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .build();
    }

    /**
     * Hashea en el registro (encode) y comprueba en el login (matches).
     * Delegating guarda el algoritmo como prefijo ("{bcrypt}...") para poder cambiarlo en el
     * futuro (ej. Argon2) sin invalidar los hashes existentes. Ver docs/spring-security.md § 6.
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    /**
     * Comprueba email + contraseña en AuthServiceImpl.login(). Spring no lo publica como bean
     * por defecto y necesitamos llamarlo nosotros. Solo se usa en el login: el resto de
     * peticiones se autentican con el JWT. Ver docs/spring-security.md § 9.
     */
    @Bean
    public AuthenticationManager authenticationManager(UserDetailsService userDetailsService,
                                                       PasswordEncoder passwordEncoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder);
        return new ProviderManager(provider);
    }
}
