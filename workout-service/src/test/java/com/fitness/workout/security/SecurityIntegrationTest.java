package com.fitness.workout.security;

import com.fitness.workout.TestcontainersConfiguration;
import com.fitness.workout.config.ApiConfig;
import com.fitness.workout.entity.UserEntity;
import com.fitness.workout.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Tests de integración de la seguridad: la petición recorre la cadena de filtros REAL.
 *
 * --- Por qué @SpringBootTest y no @WebMvcTest ---
 * Queremos probar el flujo completo: SecurityFilterChain → UserDetailsServiceImpl →
 * PasswordEncoder (BCrypt de verdad) → MySQL. Un slice test mockearía justo lo que
 * queremos comprobar.
 *
 * --- @AutoConfigureMockMvc ---
 * MockMvc simula peticiones HTTP sin arrancar un servidor real, pero SÍ pasa por los
 * filtros de Spring Security, así que un 401 aquí es el mismo 401 que vería un cliente.
 *
 * --- @Transactional ---
 * MockMvc ejecuta la petición en el mismo hilo que el test, así que los usuarios que se
 * registran dentro de un test viven en la transacción del test y se deshacen (rollback)
 * al terminar. Cada test empieza con la tabla users vacía.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class SecurityIntegrationTest {

    private static final String PROGRAMS_URL = ApiConfig.API_BASE_URL + "programs";
    private static final String REGISTER_URL = ApiConfig.API_BASE_URL + "auth/register";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    // =========================================================================
    // Autenticación (401 vs 200)
    // =========================================================================

    @Test
    void should_return401_when_requestHasNoCredentials() throws Exception {
        mockMvc.perform(get(PROGRAMS_URL))
                .andExpect(status().isUnauthorized())
                // Sin WWW-Authenticate el navegador no muestra su ventana de login ni guarda
                // credenciales que luego reenviaría solo (lo que permitiría CSRF).
                .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE));
    }

    // @WithMockUser mete un usuario ya autenticado en el SecurityContext, saltándose el
    // login. Sirve para probar "un usuario autenticado puede entrar" sin depender de la BD.
    @Test
    @WithMockUser
    void should_return200_when_userIsAuthenticated() throws Exception {
        mockMvc.perform(get(PROGRAMS_URL))
                .andExpect(status().isOk());
    }

    @Test
    void should_return200_when_httpBasicCredentialsAreValid() throws Exception {
        register("dani@a.com", "12345678");

        // httpBasic() añade "Authorization: Basic base64(email:pass)", como haría un cliente.
        mockMvc.perform(get(PROGRAMS_URL).with(httpBasic("dani@a.com", "12345678")))
                .andExpect(status().isOk());
    }

    @Test
    void should_return200_when_loginEmailHasDifferentCase() throws Exception {
        register("dani@a.com", "12345678");

        mockMvc.perform(get(PROGRAMS_URL).with(httpBasic("DANI@A.com", "12345678")))
                .andExpect(status().isOk());
    }

    @Test
    void should_return401_when_passwordIsWrong() throws Exception {
        register("dani@a.com", "12345678");

        mockMvc.perform(get(PROGRAMS_URL).with(httpBasic("dani@a.com", "incorrecta")))
                .andExpect(status().isUnauthorized())
                // Este 401 lo escribe el propio BasicAuthenticationFilter (otro camino distinto
                // al de "sin credenciales"): también debe salir sin WWW-Authenticate.
                .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE));
    }

    @Test
    void should_return401_when_userDoesNotExist() throws Exception {
        // Mismo 401 que con contraseña incorrecta: no se revela si el email existe.
        mockMvc.perform(get(PROGRAMS_URL).with(httpBasic("nadie@a.com", "12345678")))
                .andExpect(status().isUnauthorized());
    }

    // =========================================================================
    // Registro
    // =========================================================================

    @Test
    void should_return201AndNotExposeHash_when_registeringNewUser() throws Exception {
        // Solo mayúsculas, sin espacios: @Email valida ANTES de que el servicio normalice,
        // y un email con espacios alrededor no es un formato válido (→ 400).
        register("Dani@A.com", "12345678")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.email").value("dani@a.com"))
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.password").doesNotExist());
    }

    @Test
    void should_storeBcryptHash_when_registeringNewUser() throws Exception {
        register("dani@a.com", "12345678");

        UserEntity saved = userRepository.findByEmail("dani@a.com").orElseThrow();
        // DelegatingPasswordEncoder: prefijo {bcrypt} + hash BCrypt ($2a$...). Nunca en claro.
        assertThat(saved.getPasswordHash())
                .startsWith("{bcrypt}$2")
                .doesNotContain("12345678");
    }

    @Test
    void should_return409_when_emailAlreadyRegistered() throws Exception {
        register("dani@a.com", "12345678");

        // Con distinta capitalización: tras normalizar es el mismo email.
        register("DANI@a.com", "otraPass123")
                .andExpect(status().isConflict());
    }

    @Test
    void should_return400_when_registerRequestIsInvalid() throws Exception {
        // Email mal formado y contraseña de menos de 8 caracteres.
        register("no-es-un-email", "corta")
                .andExpect(status().isBadRequest());
    }

    // =========================================================================
    // CORS
    // =========================================================================

    @Test
    void should_allowPreflightWithoutCredentials_when_originIsAllowed() throws Exception {
        // El navegador envía este OPTIONS sin Authorization antes de un POST/PUT con
        // cabeceras propias. Si la seguridad lo bloqueara con 401, el front fallaría
        // con un error de CORS aunque las credenciales fueran correctas.
        mockMvc.perform(options(PROGRAMS_URL)
                        .header(HttpHeaders.ORIGIN, "http://localhost:4200")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization,content-type"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:4200"));
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    // JSON escrito a mano para que el test muestre exactamente lo que envía un cliente.
    private ResultActions register(String email, String password) throws Exception {
        String body = """
                {"email": "%s", "password": "%s", "displayName": "Dani"}
                """.formatted(email, password);
        return mockMvc.perform(post(REGISTER_URL)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }
}
