package com.fitness.workout.security;

import com.fitness.workout.TestcontainersConfiguration;
import com.fitness.workout.config.ApiConfig;
import com.fitness.workout.config.JwtProperties;
import com.fitness.workout.entity.UserEntity;
import com.fitness.workout.repository.UserRepository;
import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Tests de integración de la seguridad: la petición recorre la cadena de filtros REAL.
 *
 * --- Por qué @SpringBootTest y no @WebMvcTest ---
 * Queremos probar el flujo completo: login (UserDetailsServiceImpl → BCrypt de verdad → MySQL)
 * → JWT → SecurityFilterChain (JwtDecoder + converter). Un slice test mockearía justo lo que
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
    private static final String LOGIN_URL = ApiConfig.API_BASE_URL + "auth/login";
    // El de application-dev.properties (los tests corren con el perfil por defecto, dev).
    private static final String INVITE_CODE = "gym-dev";

    // /auth/** tiene un límite de 10 intentos por IP y minuto, y el contexto de Spring (con sus
    // cubos) se comparte entre tests. Si todos usaran la IP de MockMvc (127.0.0.1), los últimos
    // recibirían 429 según el orden de ejecución. JUnit crea una instancia por test, así que cada
    // test tiene su propia IP y su propio cubo.
    private static final AtomicInteger IP_SEQUENCE = new AtomicInteger();
    private final String clientIp = nextClientIp();

    private static String nextClientIp() {
        int n = IP_SEQUENCE.getAndIncrement();
        return "10.0.%d.%d".formatted(n / 256, n % 256);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JwtDecoder jwtDecoder;

    @Autowired
    private JwtEncoder jwtEncoder;

    @Autowired
    private JwtProperties jwtProperties;

    @Autowired
    private JwtAuthenticationConverter jwtAuthenticationConverter;

    // =========================================================================
    // Autenticación (401 vs 200)
    // =========================================================================

    @Test
    void should_return401WithErrorResponse_when_requestHasNoToken() throws Exception {
        // Camino 1 del 401: ExceptionTranslationFilter → JsonAuthenticationEntryPoint.
        mockMvc.perform(get(PROGRAMS_URL))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("Unauthorized"))
                .andExpect(jsonPath("$.message").value("Se requiere autenticación"))
                .andExpect(jsonPath("$.path").value(PROGRAMS_URL))
                .andExpect(jsonPath("$.timestamp").exists())
                // Estándar de bearer tokens (RFC 6750). No abre ventanas en el navegador.
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, startsWith("Bearer")));
    }

    // jwt() de spring-security-test mete en el SecurityContext un usuario autenticado "como si"
    // hubiera llegado con un JWT válido, sin firmar nada ni pasar por el JwtDecoder. Sirve para
    // probar "con token puedo entrar" sin depender de la BD ni del login. Es el equivalente
    // JWT de @WithMockUser. El sub tiene que ser numérico: CurrentUser lo convierte a Long
    // (por defecto jwt() usa "user").
    @Test
    void should_return200_when_requestHasJwt() throws Exception {
        mockMvc.perform(get(PROGRAMS_URL).with(jwt().jwt(j -> j.subject("1"))))
                .andExpect(status().isOk());
    }

    @Test
    void should_return200_when_bearerTokenFromLoginIsValid() throws Exception {
        // Flujo real de punta a punta: registro → login → petición con "Authorization: Bearer".
        String token = registerAndLogin("dani@a.com", "12345678");

        mockMvc.perform(get(PROGRAMS_URL).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk());
    }

    @Test
    void should_return401_when_tokenPayloadIsTampered() throws Exception {
        String token = registerAndLogin("dani@a.com", "12345678");

        // El ataque típico: decodificar el payload, cambiar USER por ADMIN y volver a codificarlo,
        // dejando la firma original. Como el atacante no tiene la clave privada, no puede recalcularla.
        String[] parts = token.split("\\.");
        String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        String tamperedPayload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.replace("\"USER\"", "\"ADMIN\"").getBytes(StandardCharsets.UTF_8));
        String tamperedToken = parts[0] + "." + tamperedPayload + "." + parts[2];

        // Camino 2 del 401: el propio BearerTokenAuthenticationFilter → JsonAuthenticationEntryPoint.
        mockMvc.perform(get(PROGRAMS_URL).header(HttpHeaders.AUTHORIZATION, "Bearer " + tamperedToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("El token no es válido o ha caducado"))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString("invalid_token")));
    }

    @Test
    void should_return401_when_tokenIsExpired() throws Exception {
        // Se firma un token válido (misma clave, RS256) pero que caducó hace una hora.
        // JwtTimestampValidator tolera 60 s de desfase de reloj; una hora queda muy fuera.
        Instant issuedAt = Instant.now().minus(Duration.ofHours(2));
        String expiredToken = jwtEncoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(SignatureAlgorithm.RS256).build(), adminClaims(issuedAt))).getTokenValue();

        assertTokenIsRejected(expiredToken);
    }

    @Test
    void should_return401_when_tokenIsSignedWithAnotherPrivateKey() throws Exception {
        // Un atacante puede generarse su propio par RSA, pero su firma no cuadra con nuestra pública.
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair attackerKeys = generator.generateKeyPair();
        RSAKey attackerJwk = new RSAKey.Builder((RSAPublicKey) attackerKeys.getPublic())
                .privateKey(attackerKeys.getPrivate())
                .build();
        String forgedToken = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(attackerJwk)))
                .encode(JwtEncoderParameters.from(
                        JwsHeader.with(SignatureAlgorithm.RS256).build(), adminClaims(Instant.now())))
                .getTokenValue();

        assertTokenIsRejected(forgedToken);
    }

    @Test
    void should_return401_when_tokenIsSignedWithHs256UsingPublicKey() throws Exception {
        // Algorithm confusion: la pública la conoce cualquiera. Si el servidor se fiara del "alg" de
        // la cabecera, la usaría como secreto HMAC y este token de ADMIN sería válido (docs/jwt.md § 5).
        SecretKeySpec publicKeyAsSecret = new SecretKeySpec(jwtProperties.publicKey().getEncoded(), "HmacSHA256");
        String forgedToken = new NimbusJwtEncoder(new ImmutableSecret<>(publicKeyAsSecret))
                .encode(JwtEncoderParameters.from(
                        JwsHeader.with(MacAlgorithm.HS256).build(), adminClaims(Instant.now())))
                .getTokenValue();

        assertTokenIsRejected(forgedToken);
    }

    @Test
    void should_return401_when_httpBasicIsUsed() throws Exception {
        // HTTP Basic ya no está activado: aunque las credenciales sean buenas, la API no las
        // acepta. La contraseña solo debe viajar en POST /auth/login.
        register("dani@a.com", "12345678");

        mockMvc.perform(get(PROGRAMS_URL).with(httpBasic("dani@a.com", "12345678")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void should_mapRolesClaimToRoleAuthorities_when_convertingJwt() throws Exception {
        String token = registerAndLogin("dani@a.com", "12345678");
        Long userId = userRepository.findByEmail("dani@a.com").orElseThrow().getId();

        // Lo mismo que hace el resource server en cada petición: decode + convert.
        AbstractAuthenticationToken authentication = jwtAuthenticationConverter.convert(jwtDecoder.decode(token));

        // ROLE_USER sale del claim "roles" gracias al converter de JwtConfig.
        // FACTOR_BEARER lo añade Spring Security 7 por su cuenta: indica CON QUÉ se autenticó
        // el usuario (aquí, un bearer token). Es la base de su soporte multifactor (MFA),
        // donde se puede exigir p. ej. FACTOR_PASSWORD + FACTOR_OTT. No lo usamos, pero está.
        assertThat(authentication.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ROLE_USER", "FACTOR_BEARER");
        // El "nombre" del usuario autenticado es el claim sub, es decir, su id.
        assertThat(authentication.getName()).isEqualTo(userId.toString());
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

    @Test
    void should_return403AndNotSaveUser_when_inviteCodeIsWrong() throws Exception {
        register("dani@a.com", "12345678", "codigo-falso")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.message").value("Código de invitación no válido"));

        assertThat(userRepository.findByEmail("dani@a.com")).isEmpty();
    }

    @Test
    void should_return403NotConflict_when_inviteCodeIsWrongAndEmailExists() throws Exception {
        register("dani@a.com", "12345678").andExpect(status().isCreated());

        // Sin código válido no se revela que el email ya tiene cuenta (sería un 409).
        register("dani@a.com", "12345678", "codigo-falso")
                .andExpect(status().isForbidden());
    }

    @Test
    void should_return400_when_inviteCodeIsMissing() throws Exception {
        mockMvc.perform(post(REGISTER_URL)
                        .with(fromIp(clientIp))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "dani@a.com", "password": "12345678", "displayName": "Dani"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0]").value(containsString("inviteCode")));
    }

    // =========================================================================
    // Límite de intentos en /auth/** (429)
    // =========================================================================

    @Test
    void should_return429WithRetryAfter_when_loginAttemptsExceedLimit() throws Exception {
        // Los 10 primeros intentos (capacity) llegan al login y fallan por credenciales.
        for (int i = 0; i < 10; i++) {
            login("nadie@a.com", "incorrecta").andExpect(status().isUnauthorized());
        }

        // El 11.º lo corta el filtro antes del controller: ni siquiera se comprueba la contraseña.
        login("nadie@a.com", "incorrecta")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, matchesPattern("[1-9]\\d*")))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.error").value("Too Many Requests"))
                .andExpect(jsonPath("$.message").value(startsWith("Demasiados intentos")))
                .andExpect(jsonPath("$.path").value(LOGIN_URL));
    }

    @Test
    void should_notLimitOtherIps_when_oneIpExceedsLimit() throws Exception {
        for (int i = 0; i < 11; i++) {
            login("nadie@a.com", "incorrecta");
        }

        // Otra IP (otro cliente) sigue teniendo sus 10 intentos.
        login("nadie@a.com", "incorrecta", "192.0.2.50")
                .andExpect(status().isUnauthorized());
    }

    @Test
    void should_notLimitProtectedEndpoints_when_authLimitIsExhausted() throws Exception {
        for (int i = 0; i < 11; i++) {
            login("nadie@a.com", "incorrecta");
        }

        // El límite solo cubre /auth/**: el resto del API sigue funcionando para esa IP.
        mockMvc.perform(get(PROGRAMS_URL).with(fromIp(clientIp)).with(jwt().jwt(j -> j.subject("1"))))
                .andExpect(status().isOk());
    }

    // =========================================================================
    // Login (JWT)
    // =========================================================================

    @Test
    void should_return200WithValidJwt_when_loginCredentialsAreValid() throws Exception {
        register("dani@a.com", "12345678");
        Long userId = userRepository.findByEmail("dani@a.com").orElseThrow().getId();

        String body = login("Dani@A.com", "12345678")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isString())
                .andExpect(jsonPath("$.expiresAt").exists())
                .andReturn().getResponse().getContentAsString();

        // Se valida el token con el MISMO JwtDecoder que usará la API: si la firma o el
        // algoritmo no cuadraran, decode() lanzaría una excepción.
        String token = JsonPath.read(body, "$.accessToken");
        Jwt jwt = jwtDecoder.decode(token);
        assertThat(jwt.getSubject()).isEqualTo(userId.toString());
        assertThat(jwt.getClaimAsString("email")).isEqualTo("dani@a.com");
        assertThat(jwt.getClaimAsStringList("roles")).containsExactly("USER");
        assertThat(jwt.getHeaders()).containsEntry("alg", "RS256");
        // exp - iat = app.jwt.expiration (1h).
        assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt())).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void should_return401WithErrorResponse_when_loginPasswordIsWrong() throws Exception {
        register("dani@a.com", "12345678");

        login("dani@a.com", "incorrecta")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.message").value("Email o contraseña incorrectos"))
                .andExpect(jsonPath("$.accessToken").doesNotExist());
    }

    @Test
    void should_return401WithSameMessage_when_loginEmailDoesNotExist() throws Exception {
        // Mismo status y mismo mensaje que con contraseña incorrecta: no se revela si el email existe.
        login("nadie@a.com", "12345678")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Email o contraseña incorrectos"));
    }

    @Test
    void should_return400_when_loginRequestHasBlankFields() throws Exception {
        login("", "")
                .andExpect(status().isBadRequest());
    }

    // =========================================================================
    // Swagger / OpenAPI
    // =========================================================================

    @Test
    void should_documentBearerSchemeAndPublicAuthEndpoints_when_requestingOpenApiSpec() throws Exception {
        // /v3/api-docs es la spec JSON que Swagger UI lee para pintar la página. Es pública
        // (PUBLIC_PATHS), por eso no lleva token.
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                // El botón Authorize pide un bearer token (JWT), ya no email/contraseña.
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.type").value("http"))
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.scheme").value("bearer"))
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.bearerFormat").value("JWT"))
                // Requisito global: todos los endpoints llevan candado...
                .andExpect(jsonPath("$.security[0].bearerAuth").exists())
                // ...salvo login y registro, que lo anulan con @SecurityRequirements vacío
                // (lista de seguridad vacía = sin candado en Swagger UI).
                .andExpect(jsonPath("$.paths['" + LOGIN_URL + "'].post.security").isEmpty())
                .andExpect(jsonPath("$.paths['" + REGISTER_URL + "'].post.security").isEmpty());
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

    // Claims correctos y vigentes 1 h desde issuedAt: si el token se rechaza, es por la firma o la fecha.
    private static JwtClaimsSet adminClaims(Instant issuedAt) {
        return JwtClaimsSet.builder()
                .subject("1")
                .claim("roles", List.of("ADMIN"))
                .issuedAt(issuedAt)
                .expiresAt(issuedAt.plus(Duration.ofHours(1)))
                .build();
    }

    private void assertTokenIsRejected(String token) throws Exception {
        mockMvc.perform(get(PROGRAMS_URL).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.message").value("El token no es válido o ha caducado"));
    }

    // JSON escrito a mano para que el test muestre exactamente lo que envía un cliente.
    private ResultActions register(String email, String password) throws Exception {
        return register(email, password, INVITE_CODE);
    }

    private ResultActions register(String email, String password, String inviteCode) throws Exception {
        String body = """
                {"email": "%s", "password": "%s", "displayName": "Dani", "inviteCode": "%s"}
                """.formatted(email, password, inviteCode);
        return mockMvc.perform(post(REGISTER_URL)
                .with(fromIp(clientIp))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions login(String email, String password) throws Exception {
        return login(email, password, clientIp);
    }

    private ResultActions login(String email, String password, String ip) throws Exception {
        String body = """
                {"email": "%s", "password": "%s"}
                """.formatted(email, password);
        return mockMvc.perform(post(LOGIN_URL)
                .with(fromIp(ip))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    // Simula la IP del cliente. En producción es la que Tomcat saca de X-Forwarded-For (vía Caddy).
    private static RequestPostProcessor fromIp(String ip) {
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    // Registra un usuario, hace login y devuelve el accessToken, como haría el front.
    private String registerAndLogin(String email, String password) throws Exception {
        register(email, password).andExpect(status().isCreated());
        String response = login(email, password)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(response, "$.accessToken");
    }
}
