# Spring Security en workout-service

Guía de cómo está montada la seguridad del servicio y por qué. Pensada para volver a ella
cuando se te haya olvidado algo: cada sección se puede leer por separado.

Todo lo específico del token (qué es un JWT, firma, secreto, login, roles, refresh tokens) está en
**[`jwt.md`](jwt.md)**. Este documento cubre lo general.

> **Estado actual:** login con `POST /auth/login` → **JWT**; el resto de endpoints exigen
> `Authorization: Bearer <token>`. Programas, sesiones y medidas tienen dueño (cada usuario ve solo lo suyo).
> El catálogo de ejercicios lo lee cualquiera, pero solo un **ADMIN** lo modifica (`@PreAuthorize`, § 11).

---

## 1. Conceptos clave

### Autenticación vs autorización

| | Pregunta | Ejemplo | Si falla |
|---|---|---|---|
| **Autenticación** | ¿Quién eres? | Comprobar el token | **401** Unauthorized |
| **Autorización** | ¿Qué puedes hacer? | ¿Este programa es tuyo? ¿Eres ADMIN? | **403** Forbidden |

El nombre "401 Unauthorized" engaña: significa **"no autenticado"** (no sé quién eres).
El 403 es "sé quién eres, pero no tienes permiso".

🎪 En el festival: sin pulsera no entras al recinto (**401**); con pulsera "General" no entras a la zona VIP (**403**).

### Stateless

Con `SessionCreationPolicy.STATELESS` el servidor **no guarda sesión** (ni `HttpSession` ni cookie
`JSESSIONID`). Cada petición se autentica por sí sola con su token.

- ✅ Cualquier instancia del servicio puede atender cualquier petición (escala sin compartir sesiones).
- ⚠️ El servidor "olvida" al usuario entre peticiones: el cliente envía el token siempre.

### CSRF (y por qué está desactivado)

CSRF (Cross-Site Request Forgery) explota credenciales que **el navegador adjunta solo**: una web
maliciosa hace un `POST` a tu API y el navegador añade tus credenciales sin que lo sepas.

El navegador solo adjunta automáticamente:
1. **Cookies**.
2. **Credenciales HTTP Basic** que el usuario escribió en la ventana nativa del navegador.

Aquí no hay ninguna de las dos: `STATELESS` (sin cookies) y sin HTTP Basic. El JWT va en la cabecera
`Authorization: Bearer`, que **solo pone el código del frontend** (Angular, Swagger) a mano, y una web
maliciosa no puede hacerlo por ti. Por eso CSRF se puede desactivar.

> ⚠️ Si algún día el token se guarda en una **cookie** (típico con refresh tokens), hay que
> **volver a activar CSRF** (ver [`jwt.md` § 12](jwt.md#12-limitaciones-y-siguientes-pasos)).

> 🔎 **CodeQL** (`java/spring-disabled-csrf-protection`) marca **cualquier** `csrf().disable()`, sin mirar
> cómo se autentica la app. Es un falso positivo revisado y descartado en GitHub con esta justificación.
> Cuando se descartó aún usábamos Basic, y sirvió para detectar el problema de la ventana del navegador (sección 10).

### CORS y el preflight

El navegador bloquea las peticiones de un origen (`localhost:4200`) a otro (`localhost:8080`)
salvo que el servidor lo permita con cabeceras CORS. Antes de un `POST`/`PUT` con cabeceras propias
(como `Authorization`), envía un **preflight** `OPTIONS` **sin credenciales**:

```
Navegador                                  API
   │  OPTIONS /programs                     │
   │  Origin: http://localhost:4200         │
   │  Access-Control-Request-Method: POST   │
   │ ─────────────────────────────────────► │   ← SIN Authorization
   │  200 + Access-Control-Allow-Origin     │
   │ ◄───────────────────────────────────── │
   │  POST /programs + Authorization        │
   │ ─────────────────────────────────────► │
```

Si la seguridad exigiera token al `OPTIONS`, respondería 401 y el navegador mostraría un **error de
CORS** aunque el token fuera bueno. Por eso el `CorsFilter` va **el primero** de la cadena (sección 3).

---

## 2. Piezas del proyecto

| Fichero | Rol |
|---|---|
| `config/SecurityConfig.java` | `SecurityFilterChain` (reglas y filtros), `PasswordEncoder`, `AuthenticationManager` |
| `config/JwtConfig.java` / `JwtProperties.java` | `JwtEncoder`, `JwtDecoder`, converter de roles, claves RSA → ver [`jwt.md`](jwt.md) |
| `config/CorsConfig.java` | Bean `CorsConfigurationSource` que usa el `CorsFilter` |
| `config/OpenApiConfig.java` | Esquema `bearerAuth` → botón **Authorize** en Swagger UI |
| `security/SecurityUser.java` | Adaptador `UserEntity` → `UserDetails` (solo en el login) |
| `security/UserDetailsServiceImpl.java` | Carga el usuario por email (solo en el login) |
| `security/JwtTokenProvider.java` | Construye y firma el JWT |
| `security/JsonAuthenticationEntryPoint.java` | 401 con `ErrorResponse` |
| `security/JsonAccessDeniedHandler.java` | 403 con `ErrorResponse` |
| `security/SecurityErrorResponseWriter.java` | Escribe el `ErrorResponse` desde un filtro (lo usan los dos anteriores) |
| `entity/UserEntity.java` · `enums/Role.java` | Usuario en BD (tabla `users`, `V9__users.sql`) y `USER`/`ADMIN` |
| `security/CurrentUser.java` | Id del usuario de la petición actual (`sub` del token) → ver [`jwt.md` § 8](jwt.md#8-roles-del-claim-a-las-authorities) |
| `security/AuthRateLimitFilter.java` / `AuthRateLimiter.java` | Límite de intentos por IP en `/auth/**` (→ 429, § 12) |
| `config/AuthProperties.java` · `validation/InviteCodeValidator.java` | Código de invitación del registro (→ 403, § 12) |
| `util/EmailUtils.java` | Normaliza el email (`trim` + minúsculas) en registro **y** login |
| `validation/UserValidator.java` | Email no duplicado (→ 409) |
| `service/AuthService(Impl).java` | Registro y login |
| `controller/AuthController.java` | `POST /auth/register` y `POST /auth/login` |

### Por qué `UserEntity` NO implementa `UserDetails`

Spring Security trabaja con la interfaz `UserDetails` (`getUsername`, `getPassword`, `getAuthorities`…).
Que la entidad la implementara acoplaría el dominio al framework. Se usa el **patrón Adapter**:

```
UserEntity (dominio)            SecurityUser (adaptador)          Spring Security
─────────────────────           ────────────────────────          ───────────────
email            ───────────►   getUsername()          ───────►   "dani@a.com"
passwordHash     ───────────►   getPassword()          ───────►   "{bcrypt}$2a$10$..."
role = USER      ───────────►   getAuthorities()       ───────►   [ROLE_USER]
id, role         ───────────►   getId(), getRole()     ───────►   (para construir el JWT)
```

🔌 Como un adaptador de enchufe de viaje: ni tu cargador ni la pared cambian, el adaptador traduce.

### Roles y el prefijo `ROLE_`

Spring representa permisos como **authorities** (strings). Por convención, un **rol** es una authority
con prefijo `ROLE_`:

- `hasRole("ADMIN")` busca `"ROLE_ADMIN"` (añade el prefijo solo).
- `hasAuthority("ROLE_ADMIN")` busca el string exacto.

En el login, `SecurityUser` da `ROLE_USER`. En el resto de peticiones las authorities salen del claim
`roles` del token ([`jwt.md` § 8](jwt.md#8-roles-del-claim-a-las-authorities)).

---

## 3. La cadena de filtros (`SecurityFilterChain`)

Antes de llegar a tu controller, toda petición atraviesa una fila de **filtros**. Cada uno hace una
cosa; si uno rechaza la petición, **el controller ni se entera**.

🎪 Son los controles del festival en fila: el de la mochila, el que mira la pulsera, el que mira si
la zona es VIP. Si uno te para, no llegas al escenario.

```
                         ┌───────────────────── Spring Security ─────────────────────┐
Petición HTTP ──► Tomcat ──► DelegatingFilterProxy ──► FilterChainProxy                │
                         │     ▼                                                       │
                         │   CorsFilter                       ← responde el preflight  │
                         │     ▼                                                       │
                         │   BearerTokenAuthenticationFilter  ← valida el JWT          │
                         │     ▼                                                       │
                         │   ExceptionTranslationFilter       ← excepciones → 401/403  │
                         │     ▼                                                       │
                         │   AuthorizationFilter              ← ¿ruta pública? ¿rol?   │
                         └─────┼─────────────────────────────────────────────────────┘
                               ▼
                         DispatcherServlet ──► @RestControllerAdvice / @RestController ──► Service
```

- **`DelegatingFilterProxy`**: filtro normal de Servlet que Tomcat conoce; delega en un bean de Spring.
- **`FilterChainProxy`**: elige qué `SecurityFilterChain` aplica y ejecuta sus filtros.

> 💡 Para ver la lista real de filtros: `logging.level.org.springframework.security=TRACE` en
> `application-dev.properties`. Al arrancar verás `Will secure any request with filters: [...]` y en cada
> petición `Invoking BearerTokenAuthenticationFilter (x/y)`. Quítalo después: es muy ruidoso.

### La configuración, línea a línea

```java
http
    .cors(Customizer.withDefaults())          // 1. CorsFilter con el bean de CorsConfig
    .csrf(AbstractHttpConfigurer::disable)    // 2. sin cookies ni Basic → CSRF no aplica
    .sessionManagement(s -> s.sessionCreationPolicy(STATELESS))  // 3. sin sesión
    .authorizeHttpRequests(auth -> auth       // 4. reglas: gana la PRIMERA que encaja
        .requestMatchers(PUBLIC_PATHS).permitAll()
        .anyRequest().authenticated())        //    anyRequest() SIEMPRE al final
    .oauth2ResourceServer(oauth2 -> oauth2    // 5. BearerTokenAuthenticationFilter (JWT)
        .jwt(Customizer.withDefaults())       //    usa los beans de JwtConfig
        .authenticationEntryPoint(entryPoint))//    401 de token inválido
    .exceptionHandling(e -> e                 // 6. ExceptionTranslationFilter
        .authenticationEntryPoint(entryPoint) //    401 sin token
        .accessDeniedHandler(deniedHandler))  //    403
    .build();
```

"Resource server" es el término de OAuth2 para "una API que acepta tokens". `withDefaults()` basta
porque Spring busca por tipo el `JwtDecoder` y el `JwtAuthenticationConverter`.

### Rutas públicas (`PUBLIC_PATHS`)

| Ruta | Por qué es pública |
|---|---|
| `/api/workout-service/auth/**` | Para registrarte o hacer login no puedes tener ya un token |
| `/swagger-ui.html`, `/swagger-ui/**`, `/v3/api-docs/**` | Documentación del API |
| `/actuator/health` | Health check para Docker / balanceador |
| `/error` | Si algo falla fuera del `GlobalExceptionHandler`, Spring reenvía a `/error`. Protegido, verías un **401 que tapa el error real** |

---

## 4. Errores de seguridad: 401 y 403

### Por qué no basta con el `GlobalExceptionHandler`

```
Petición → [ filtros de Spring Security ] → DispatcherServlet → @RestControllerAdvice → Controller
                      ↑
       el 401/403 se responde AQUÍ: la petición nunca llega al DispatcherServlet,
       así que GlobalExceptionHandler ni se entera
```

🎪 El `GlobalExceptionHandler` es el servicio de atención al cliente **dentro** del recinto. Si el de la
puerta no te deja pasar, nunca llegas a hablar con él: la respuesta te la da el de la puerta.

Por eso hay dos piezas propias que escriben **el mismo JSON** que el resto de errores:

| Pieza | Cuándo | Respuesta |
|---|---|---|
| `JsonAuthenticationEntryPoint` | No autenticado | **401** + `ErrorResponse` + `WWW-Authenticate: Bearer` |
| `JsonAccessDeniedHandler` | Autenticado sin permiso | **403** + `ErrorResponse` |

Las dos usan `SecurityErrorResponseWriter`, que serializa con el **mismo `JsonMapper` (Jackson 3)** que
Spring MVC. Así un 401 sale con el mismo formato que un 404 (incluido el `timestamp`). Desde un filtro
no hay `ResponseEntity`: hay que poner a mano status, `Content-Type` (con `UTF-8`, si no los acentos
llegan rotos) y cuerpo.

```json
{
  "status": 401,
  "error": "Unauthorized",
  "message": "El token no es válido o ha caducado",
  "timestamp": "2026-12-02T10:15:30.123Z",
  "path": "/api/workout-service/programs"
}
```

El entry point distingue dos mensajes: *"Se requiere autenticación"* (sin token) y *"El token no es
válido o ha caducado"* (token malo), para que el front sepa que debe volver a pedir el login. El detalle
exacto (firma, caducado…) no va en el cuerpo, solo en la cabecera estándar `WWW-Authenticate`
(RFC 6750). Esa cabecera, a diferencia de `WWW-Authenticate: Basic`, **no abre ninguna ventana** en el navegador.

### Los dos caminos del 401 (por qué se configura en dos sitios)

```
Sin token      → AuthorizationFilter lanza excepción → ExceptionTranslationFilter ─┐
                                                       .exceptionHandling(...)      ├→ JsonAuthenticationEntryPoint
Token inválido → BearerTokenAuthenticationFilter falla ────────────────────────────┘
                 .oauth2ResourceServer(o -> o.authenticationEntryPoint(...))

Con token pero sin rol → ExceptionTranslationFilter → .accessDeniedHandler(...) → JsonAccessDeniedHandler
```

- **Sin token**, `BearerTokenAuthenticationFilter` no rechaza nada: deja pasar. `AnonymousAuthenticationFilter`
  mete un usuario "anónimo", `AuthorizationFilter` ve que la ruta exige `authenticated()` y lanza
  `AccessDeniedException`, y `ExceptionTranslationFilter` ve que es anónimo y la convierte en **401** (no 403).
- **Token inválido**: el propio `BearerTokenAuthenticationFilter` llama al entry point y corta.

`oauth2ResourceServer()` también registra su entry point en el `ExceptionTranslationFilter`, pero solo para
peticiones "tipo API" (según `Accept`, `X-Requested-With` o si llevan token). Configurarlo además en
`exceptionHandling()` hace que se aplique a **todas**, por ejemplo al abrir la URL en el navegador.

### Resumen de respuestas

| Situación | Código | Quién responde |
|---|---|---|
| Ruta protegida sin token | **401** | `ExceptionTranslationFilter` → `JsonAuthenticationEntryPoint` |
| Token manipulado, caducado o mal formado | **401** | `BearerTokenAuthenticationFilter` → `JsonAuthenticationEntryPoint` |
| Sin el rol necesario, regla **por URL** (`authorizeHttpRequests`) | **403** | `ExceptionTranslationFilter` → `JsonAccessDeniedHandler` |
| Sin el rol necesario, regla **por método** (`@PreAuthorize`) | **403** | `GlobalExceptionHandler` (se lanza **dentro** del controller, § 11) |
| Login con credenciales malas | **401** | `GlobalExceptionHandler` (se lanza **dentro** de un controller) |
| Registro / login con datos inválidos | **400** | `GlobalExceptionHandler` |
| Registro con código de invitación incorrecto | **403** | `GlobalExceptionHandler` (`InvalidInviteCodeException`, § 12) |
| Registro con email existente | **409** | `GlobalExceptionHandler` |
| Más de 10 intentos por minuto en `/auth/**` desde la misma IP | **429** | `AuthRateLimitFilter` (un filtro, § 12) |

> Hoy todas las reglas de rol del proyecto son `@PreAuthorize`, así que el 403 real lo escribe el
> `GlobalExceptionHandler`. `JsonAccessDeniedHandler` se queda como red para cualquier regla por URL futura;
> los dos usan el mismo mensaje (`JsonAccessDeniedHandler.FORBIDDEN_MESSAGE`).

---

## 5. Flujo del registro

`POST /api/workout-service/auth/register` con `{"email", "password", "displayName", "inviteCode"}`

```
Cadena de filtros → AuthRateLimitFilter (¿quedan intentos para esta IP?)   ✗ → 429
                  → ruta en PUBLIC_PATHS → permitAll() → pasa sin token
  ▼
AuthController         @Valid: @Email, @NotBlank, @Size(max=255), password @Size(min=8, max=72)   ✗ → 400
  ▼
AuthServiceImpl.register()
  │ 0. inviteCodeValidator.validate(request.inviteCode())   ✗ → InvalidInviteCodeException → 403
  │ 1. email = EmailUtils.normalize(request.email())        "Dani@A.com" → "dani@a.com"
  │ 2. userValidator.validateForRegister(email)             ✗ → ConflictException → 409
  │ 3. user = userMapper.toEntity(request)                  solo copia displayName
  │ 4. user.setEmail(email)
  │ 5. user.setPasswordHash(passwordEncoder.encode(pass))   → "{bcrypt}$2a$10$..."
  │ 6. user.setRole(Role.USER)                              NUNCA desde el request
  │ 7. userRepository.save(user)
  ▼
201 Created + UserResponse   (sin passwordHash)
```

### Decisiones del registro

- **El rol lo pone el servidor**: si viniera en el request, cualquiera se registraría como `ADMIN`.
  Los `ADMIN` se crean por migración Flyway o SQL directo.
- **El mapper ignora email, passwordHash y role**: deja claro qué datos confiamos al cliente (solo `displayName`).
- **El email se normaliza en registro Y login** (`EmailUtils`). Si solo fuera en uno, `Dani@A.com` no
  encontraría a `dani@a.com`. Con `toLowerCase(Locale.ROOT)`: sin locale, en turco `I` → `ı`.
- **`@Email` valida antes de normalizar**: un email con espacios alrededor da 400.
- **Condición de carrera**: dos registros simultáneos pueden pasar ambos el `existsByEmail`. La constraint
  `uk_users_email` frena el segundo (`DataIntegrityViolationException` → 409).
  **El check da el mensaje claro; la constraint es la garantía real.**
- **Se loguea el id, no el email**: sin datos personales en los logs.
- ⚠️ El registro **sí** revela si un email existe (409), a diferencia del login. Es un compromiso habitual por usabilidad.
  Lo mitiga el código de invitación (§ 12): se comprueba **antes** que el email, así que solo quien
  tiene el código puede llegar a ver un 409.

---

## 6. Contraseñas: hash, BCrypt y `DelegatingPasswordEncoder`

### Por qué hash y no cifrado

- **Cifrar** es reversible: con la clave se recupera la contraseña. Si roban BD y clave, lo tienen todo.
- **Hashear** es de un solo sentido. Para comprobar un login se hashea lo recibido y se compara.

🥩 Hashear es como picar carne: de un filete sale siempre la misma carne picada, pero de la carne picada
no puedes volver al filete.

### Por qué BCrypt y no SHA-256

| | SHA-256 | BCrypt |
|---|---|---|
| Velocidad | Rapidísimo (miles de millones/s en GPU) | **Lento a propósito** (coste configurable) |
| Sal | Hay que gestionarla a mano | **Incluida** y aleatoria en cada hash |
| Fuerza bruta | Barata | Carísima |

En contraseñas, que el algoritmo sea rápido **es un defecto**: facilita probar millones de combinaciones.

### Anatomía de un hash guardado

```
{bcrypt}$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy
└──┬───┘ │  │  └─────────┬──────────┘└──────────────┬───────────────┘
 prefijo │  │       sal (22 chars)            hash (31 chars)
 (Delegating) └ coste: 10 → 2^10 = 1024 rondas
         └ versión de BCrypt
```

- La **sal** hace que dos usuarios con la misma contraseña tengan hashes distintos.
- El **coste** va dentro del hash: se puede subir en el futuro sin romper los antiguos.

### `DelegatingPasswordEncoder` (el que usamos)

`PasswordEncoderFactories.createDelegatingPasswordEncoder()` tiene un mapa `{id → encoder}`
(`bcrypt`, `argon2`, `pbkdf2`…) y uno por defecto (`bcrypt`).

- `encode()` → usa el por defecto y añade el prefijo `{bcrypt}`.
- `matches()` → lee el prefijo y delega en el encoder correspondiente.

**Ventaja:** cambiar de algoritmo (p. ej. a Argon2) sin romper a los usuarios existentes. Por eso
`password_hash` es `VARCHAR(255)`: un `{argon2}…` ocupa ~105 caracteres.

**Pegas:**
- Un hash **sin prefijo** falla: `There is no password encoder mapped for the id 'null'`. Ojo al
  insertar usuarios a mano (seed o migración SQL).
- `{noop}password` guarda la contraseña **en claro**. Solo para ejemplos.

### El límite de 72 bytes

BCrypt solo usa los primeros **72 bytes**. En Spring Security 7, `encode()` lanza
`IllegalArgumentException` con una más larga (sería un 500 en el registro), por eso `RegisterRequest`
limita a `@Size(max = 72)`. Son **bytes, no caracteres**: una `ñ` ocupa 2. Al comprobar (`matches`)
no se lanza: una contraseña larga en el login simplemente da 401.

---

## 7. CORS integrado en Spring Security

`CorsConfig` expone un bean `CorsConfigurationSource`. `.cors(withDefaults())` en `SecurityConfig` lo
detecta y lo aplica en el `CorsFilter`, **al principio** de la cadena. (Antes era un `WebMvcConfigurer`,
que aplica CORS en el `DispatcherServlet`, **después** de la seguridad: el preflight moría con 401.)

- Origen permitido: `app.cors.allowed-origins` (dev: `localhost:4200`; prod: `CORS_ORIGIN`).
- **`allowCredentials` desactivado**: solo hace falta para enviar **cookies** entre dominios. El token
  va en una cabecera que el frontend añade explícitamente.

---

## 8. Testing

| Test | Tipo | Qué cubre |
|---|---|---|
| `AuthServiceImplTest` | Unitario (Mockito) | Registro (qué se guarda) y login (token o excepción, sin capturarla) |
| `UserValidatorTest` | Unitario | Email libre / duplicado |
| `UserDetailsServiceImplTest` | Unitario | Traducción a `UserDetails`, normalización, `UsernameNotFoundException` |
| `JsonAccessDeniedHandlerTest` | Unitario (`MockHttpServletRequest/Response`) | 403 con `ErrorResponse` desde un filtro (camino de las reglas por URL) |
| `SecurityIntegrationTest` | Integración (`@SpringBootTest` + MockMvc + Testcontainers) | Cadena de filtros real: 401/200, registro, login, JWT ([`jwt.md` § 10](jwt.md#10-tests)), preflight CORS, spec de Swagger |
| `OwnershipIntegrationTest` | Integración | Un usuario no ve ni toca los programas, rutinas y sesiones de otro (404) |
| `CatalogAuthorizationIntegrationTest` | Integración | Catálogo: USER lee (200) pero no escribe (403 con `ErrorResponse`); ADMIN crea (201) |

- **MockMvc** no arranca un servidor, pero **sí** pasa por los filtros: un 401 aquí es el que vería un cliente.
- **`@Transactional`** en la clase de integración hace rollback tras cada test (MockMvc corre en el mismo
  hilo), así que cada test empieza con la tabla `users` vacía.
- **Claves JWT en tests**: `TestcontainersConfiguration` genera un par RSA nuevo en cada ejecución con un
  `DynamicPropertyRegistrar`. No hay ninguna clave versionada.

---

## 9. Recorrido depurando el login

Contrastado con **Spring Security 7.1.3**. Lo que pasa dentro de `authenticationManager.authenticate()`
en `AuthServiceImpl.login()`. (El recorrido de una petición **con token** está en [`jwt.md` § 11](jwt.md#11-recorrido-depurando).)

```bash
curl -i -X POST http://localhost:8080/api/workout-service/auth/login \
  -H "Content-Type: application/json" -d '{"email":"dani@a.com","password":"12345678"}'
```

### Breakpoint 1 — `UserDetailsServiceImpl.loadUserByUsername` (nuestro código)

Stack trace (panel *Frames*), de abajo arriba, aproximadamente:

```
UserDetailsServiceImpl.loadUserByUsername        ← nuestro código
DaoAuthenticationProvider.retrieveUser
AbstractUserDetailsAuthenticationProvider.authenticate
ProviderManager.authenticate                     ← nuestro bean de SecurityConfig
AuthServiceImpl.login                            ← nuestro código
AuthController.login
... (DispatcherServlet, filtros, Tomcat)
```

- **`ProviderManager`** recorre sus `AuthenticationProvider` y usa el que `supports()` el token
  (`UsernamePasswordAuthenticationToken`): el `DaoAuthenticationProvider`.
- **`DaoAuthenticationProvider`** ("Data Access Object") autentica contra un almacén de usuarios: nuestra BD,
  vía `UserDetailsService`.
- Justo antes de llamarnos, `prepareTimingAttackProtection()` hashea (la primera vez) una contraseña falsa fija.

**Si el usuario no existe:**
1. Nuestro código lanza `UsernameNotFoundException`.
2. `retrieveUser` la captura y ejecuta un `matches()` de BCrypt contra el hash falso: **no sirve para nada salvo
   tardar lo mismo** que un login real, para que no se pueda adivinar qué emails existen midiendo el tiempo.
3. Como `hideUserNotFoundExceptions = true`, se sustituye por `BadCredentialsException("Bad credentials")`.
4. Sube hasta `AuthServiceImpl` → `GlobalExceptionHandler` → 401 idéntico al de contraseña incorrecta.

### Breakpoint 2 — `DaoAuthenticationProvider.additionalAuthenticationChecks`

```java
if (!this.passwordEncoder.get().matches(presentedPassword, userDetails.getPassword())) {
    throw new BadCredentialsException("Bad credentials");
}
```

- `presentedPassword` = `"12345678"`; `userDetails.getPassword()` = `"{bcrypt}$2a$10$..."`.
- Entrando en `matches` (`F7`): `DelegatingPasswordEncoder` → `BCryptPasswordEncoder` → `BCrypt.checkpw`, que
  **vuelve a hashear** la contraseña con la sal y el coste del hash guardado y compara. Es la línea lenta (a propósito).
- Antes, `preAuthenticationChecks` mira `isAccountNonLocked`, `isEnabled`, `isAccountNonExpired`; después,
  `postAuthenticationChecks` mira `isCredentialsNonExpired`. `SecurityUser` no los sobrescribe → `true`.

### Breakpoint 3 — vuelta a `AuthServiceImpl.login`

Evalúa `authentication`:

```
UsernamePasswordAuthenticationToken
├── principal     = SecurityUser                  ← el objeto que devolvió loadUserByUsername
├── credentials   = null                          ← ProviderManager las borra (eraseCredentials)
├── authorities   = [ROLE_USER, FACTOR_PASSWORD]  ← FACTOR_PASSWORD: Spring Security 7 (MFA)
└── authenticated = true
```

De aquí se saca el `SecurityUser` para `JwtTokenProvider.generateToken()`. Este `Authentication` **no** se
guarda en ningún sitio: solo sirve para emitir el token.

---

## 10. Historia: de HTTP Basic a JWT

La primera versión (tarjeta "Añadir usuarios y Spring Security con HTTP Basic") enviaba
`Authorization: Basic base64(email:contraseña)` en **cada** petición. Se cambió a JWT por lo que explica
[`jwt.md` § 1](jwt.md#1-el-problema-por-qué-jwt). Lo que nos dejó como aprendizaje:

- **La ventana nativa del navegador y CSRF.** Con el entry point por defecto de Basic, el 401 llevaba
  `WWW-Authenticate: Basic`; el navegador mostraba su ventana de login, **guardaba** las credenciales y las
  **reenviaba solo** en cada petición, como una cookie → riesgo de CSRF. Se resolvió con un 401 sin esa
  cabecera (`HttpStatusEntryPoint`). Lo detectó el aviso de CodeQL al desactivar CSRF.
- **Coste por petición.** Cada petición pagaba un BCrypt y una consulta a la BD. Con JWT, solo el login.
- **Qué se reutilizó:** `UserDetailsServiceImpl`, `SecurityUser`, el `PasswordEncoder` y el
  `DaoAuthenticationProvider` siguen siendo los mismos; solo cambió **cuándo** se usan (solo en el login).

---

## 11. Autorización por rol: `@PreAuthorize` en cada endpoint

El catálogo (`/exercise-templates`) es compartido: si cualquiera pudiera borrar "Press banca", se lo
quitaría a todos. Regla: **leer** (`GET`) cualquier usuario autenticado; **crear, editar y borrar** solo `ADMIN`.

🎪 La pulsera "General" te deja ver el escenario; solo la de "Staff" te deja subir a montarlo.

### Dos sitios donde poner la regla

| | Por URL (`SecurityFilterChain`) | Por método (`@PreAuthorize`) ✅ |
|---|---|---|
| Cómo | `.requestMatchers(HttpMethod.POST, ".../exercise-templates/**").hasRole("ADMIN")` | `@PreAuthorize("hasRole('ADMIN')")` encima del método |
| Dónde se lee | En `SecurityConfig`, lejos del controller | Junto al `@PostMapping` que protege |
| Si cambias la URL o el método HTTP | La regla deja de encajar **sin avisar** → endpoint abierto | La regla viaja con el método |
| Endpoint nuevo en el futuro | Hay que acordarse de ir a `SecurityConfig` | Lo ves al copiar el endpoint de al lado |
| Quién responde el 403 | `JsonAccessDeniedHandler` (filtro) | `GlobalExceptionHandler` (ver abajo) |

**Elegida: por método, en el controller.** Al leer `ExerciseTemplateController` se ve qué endpoint exige
qué rol, y es la opción más difícil de olvidar cuando dentro de seis meses añadas otro endpoint al catálogo.
`SecurityConfig` se queda con lo **general** (rutas públicas vs `authenticated()`); los **roles**, en cada endpoint.

¿Controller o servicio? En el servicio protegería también a cualquier otro llamante futuro de ese método,
pero el controller es donde está el contrato HTTP (y el `@ApiResponse(403)`), así que se ve más claro qué
endpoint está protegido. Si algún día un servicio se reutiliza desde otro sitio (un consumer de RabbitMQ, un job),
se reconsidera.

### Cómo se activa

1. `@EnableMethodSecurity` en `SecurityConfig`. Sin ella, `@PreAuthorize` **se ignora en silencio** (el
   endpoint queda abierto). Por eso los tests de 403 son obligatorios.
2. En cada endpoint de escritura:

```java
@Operation(summary = "Crear un nuevo ejercicio en el catálogo")
@ApiResponse(responseCode = "201", description = "Ejercicio creado correctamente")
@ApiResponse(responseCode = "403", description = "Solo un administrador puede modificar el catálogo")
@PreAuthorize("hasRole('ADMIN')")
@PostMapping
public ResponseEntity<ExerciseTemplateResponse> create(...)
```

`hasRole('ADMIN')` busca la authority `ROLE_ADMIN`, que `JwtConfig` saca del claim `roles` del token
([`jwt.md` § 8](jwt.md#8-roles-del-claim-a-las-authorities)). El rol va **dentro del JWT**: si promocionas a
alguien a ADMIN, tiene que volver a hacer login para que su token nuevo lo lleve.

### Cómo funciona por dentro

`@EnableMethodSecurity` envuelve el controller en un **proxy** (AOP, como `@Transactional`). Antes de entrar
al método, el proxy evalúa la expresión con el `Authentication` del `SecurityContext`; si no cumple, lanza
`AuthorizationDeniedException` (subclase de `AccessDeniedException`) y **el método no llega a ejecutarse**.

```
Filtros (autenticado ✔) → DispatcherServlet → proxy @PreAuthorize ──✘──► AccessDeniedException
                                                    │                          │
                                                    ✔                          ▼
                                                    ▼              GlobalExceptionHandler → 403
                                              create(...) real
```

### Por qué el 403 lo responde el `GlobalExceptionHandler`

A diferencia de las reglas por URL (§ 4), aquí la excepción nace **dentro** del `DispatcherServlet`, así
que la ve el `@RestControllerAdvice`. Sin un handler propio, la atraparía el de `Exception.class` → **500**.
Por eso hay `handleAccessDenied` → 403, con el mismo mensaje que `JsonAccessDeniedHandler`: el cliente
recibe el mismo JSON venga el 403 de donde venga.

> ⚠️ Siempre que haya un `@ExceptionHandler(Exception.class)` y uses `@PreAuthorize`, necesitas el handler
> de `AccessDeniedException`. Es un error típico: el test de 403 lo detecta al instante.

### Checklist para un endpoint con rol

- `@PreAuthorize("hasRole('...')")` en el método del controller (literal, sin constantes: se lee qué exige).
- `@ApiResponse(responseCode = "403", ...)` para que Swagger lo documente.
- Test de integración con `jwt().authorities(new SimpleGrantedAuthority("ROLE_USER"))` → 403 y con
  `ROLE_ADMIN` → 2xx (modelo: `CatalogAuthorizationIntegrationTest`). Ojo: `jwt()` a secas trae `SCOPE_read`,
  que no es ningún rol.
- **No** añadir la ruta a `SecurityConfig`: ahí solo van las públicas.

### Cómo se consigue un ADMIN

Por la API no se puede: el registro siempre crea `USER` (si no, cualquiera se haría admin a sí mismo).
**Decisión actual:** no hay mecanismo automático (ni `ApplicationRunner` ni seed en Flyway); hay un único
usuario que se promociona a mano en la BD local:

```sql
UPDATE users SET role = 'ADMIN' WHERE email = '<tu-email>';
```

Después hay que **volver a hacer login**: el rol va dentro del JWT y el token antiguo sigue diciendo `USER`
hasta que caduque.

> Si algún día hay un entorno compartido o de producción, esto se queda corto: la opción natural es un
> `ApplicationRunner` que promociona el email de la variable de entorno `ADMIN_EMAIL` al arrancar (sin
> contraseñas en el repo).

---

## 12. Proteger el registro y el login frente a abusos

### El problema

En cuanto el API está en Internet, los bots lo encuentran: escanean todas las IPs continuamente.
Contra `/auth/**` hay dos ataques típicos:

1. **Registro masivo**: crear miles de cuentas basura que llenan la base de datos.
2. **Fuerza bruta contra el login**: probar miles de contraseñas contra `/auth/login` hasta acertar
   la de alguien.

BCrypt hace lento **cada** intento (§ 6), pero no impide que se intente un millón de veces, y cada
intento gasta CPU del servidor. Para una app que solo usan amigos, la defensa más simple combina dos piezas:

| Pieza | Frena | Dónde |
|---|---|---|
| **Código de invitación** | El registro masivo: sin el código nadie crea cuenta | `InviteCodeValidator` (servicio) |
| **Límite de intentos por IP** | La fuerza bruta, y el gasto de CPU de cualquier abuso de `/auth/**` | `AuthRateLimitFilter` (cadena de filtros) |

Es lo que OWASP llama **API4 – Unrestricted Resource Consumption**: no limitar cuánto puede pedir un cliente.

### Código de invitación

- El registro exige `inviteCode`. Se compara con `app.auth.invite-code`, que en producción viene de
  la variable de entorno `INVITE_CODE` (en dev vale `gym-dev`, fijo en `application-dev.properties`).
- Si no coincide → `InvalidInviteCodeException` → **403** "Código de invitación no válido".
  403 y no 401: no hay credenciales de usuario que corregir; el servidor se niega a crear la cuenta.
- **Va lo primero en `register()`**, antes de mirar si el email existe. Si fuera después, cualquiera
  sin código podría usar el 409 para averiguar qué emails tienen cuenta.
- **Comparación en tiempo constante** con `MessageDigest.isEqual`. `equals()` termina en el primer
  carácter distinto: midiendo cuánto tarda la respuesta, en teoría se puede adivinar el código carácter
  a carácter. Con el límite de intentos este ataque es casi imposible, pero es buena costumbre con secretos.
- Para cambiar el código: editar `INVITE_CODE` en el `.env` del servidor y recrear el contenedor del API
  (`docker compose up -d api`). Las cuentas ya creadas no se ven afectadas.

### Rate limiting con token bucket (Bucket4j)

**Rate limiting** = contar las peticiones de cada cliente en un periodo y rechazar las que se pasen.
La respuesta estándar es **429 Too Many Requests** con la cabecera `Retry-After: <segundos>`.

Bucket4j usa el algoritmo **token bucket** (cubo de fichas):

```
Cubo de 10 fichas, se rellena a 10 por minuto (una cada 6 s)

  petición → ¿queda ficha? ── sí → gasta una y pasa
                           └─ no → 429, Retry-After = segundos hasta la siguiente ficha
```

- Permite **ráfagas pequeñas** (equivocarse dos veces seguidas no castiga) pero corta los ataques
  sostenidos: como mucho 10 intentos por minuto y IP, en vez de cientos por segundo.
- `refillGreedy` devuelve las fichas **poco a poco** (una cada 6 s), no las 10 de golpe al final del
  minuto. Por eso el `Retry-After` suele ser de unos pocos segundos.
- Un cubo por IP y para todo `/auth/**`: login y registro comparten contador. El registro del front
  gasta 2 fichas (registro + login automático).
- Configurable en `application.properties`: `app.auth.rate-limit.capacity` y `app.auth.rate-limit.refill-period`.

**Dónde viven los cubos.** En memoria, en una caché de **Caffeine** (`AuthRateLimiter`). Vale porque
solo hay **una instancia** del API; con varias, cada una tendría su propio contador y habría que
compartirlo (Redis…). Dos detalles para que la memoria no crezca sin límite:

- `expireAfterAccess(refillPeriod)`: un cubo que lleva un minuto sin usarse ya se ha rellenado entero,
  es igual que uno nuevo, así que se puede borrar sin cambiar nada. Un `ConcurrentHashMap` normal guardaría
  para siempre cada IP que haya llamado alguna vez.
- `maximumSize(100_000)`: si alguien rota miles de IPs, Caffeine descarta las menos usadas.

Al reiniciar el API los contadores empiezan de cero. Para este uso da igual.

### Por qué un filtro y dónde va

El límite se comprueba en `AuthRateLimitFilter` (un `OncePerRequestFilter`), dentro de la
`SecurityFilterChain`, justo después de CORS y antes de `BearerTokenAuthenticationFilter`:

```
CorsFilter → AuthRateLimitFilter → BearerTokenAuthenticationFilter → ... → AuthController
                     │
                     └─ sin fichas: escribe el 429 y NO llama a filterChain.doFilter()
                        (la petición nunca llega al controller ni a BCrypt)
```

- **Antes del controller**: un ataque se corta sin gastar CPU en BCrypt ni consultar la BD.
- `shouldNotFilter()` lo limita a `/auth/**` (y deja pasar el preflight `OPTIONS`): el resto del API
  no tiene límite.
- El 429 lo escribe `SecurityErrorResponseWriter`, como el 401 de § 4: en un filtro no hay
  `GlobalExceptionHandler`, así que el `ErrorResponse` se escribe a mano.
- **No es un `@Component`**: Spring Boot registra cualquier bean `Filter` también como filtro del
  servlet, **fuera** de la cadena de seguridad, y se ejecutaría dos veces. Por eso `SecurityConfig`
  lo crea con `new` y lo añade con `addFilterBefore`.

### La IP real detrás de Caddy

Todas las peticiones llegan a Spring **desde Caddy**, así que sin más `request.getRemoteAddr()` sería
siempre la IP de Caddy: un solo cubo para todo el mundo, y un atacante bloquearía a todos los usuarios.

La IP del cliente viaja en la cabecera `X-Forwarded-For`, que añade Caddy. Con
`server.forward-headers-strategy=native` (ya puesto en `application-prod.properties` por CORS, ver
`setup-prod.md` § 8), Tomcat la lee y `getRemoteAddr()` pasa a devolver la IP real.

**Por qué fiarse de esa cabecera es seguro aquí.** Cualquiera puede enviar un `X-Forwarded-For`
inventado para hacerse pasar por otra IP en cada intento. No sirve de nada porque:

1. **El API no es accesible directamente**: no tiene `ports` en `compose.prod.yaml`; solo le llega lo
   que reenvía Caddy por la red interna de Docker.
2. **Caddy no se fía del `X-Forwarded-For` que le llega de Internet**: por defecto lo descarta y pone
   la IP real de quien se conecta.
3. **Tomcat (`native`) solo acepta la cabecera si viene de una IP interna** (la red de Docker).

Si algún día el API se publicara sin Caddy, esta cabecera se podría falsificar y el límite no valdría.

> `native` vs `framework`: las dos leen `X-Forwarded-*`. `framework` lo hace un filtro de Spring que
> se fía de la cabecera venga de donde venga; `native` lo hace Tomcat y solo si viene de un proxy
> interno, que es más seguro. Por eso nos quedamos con `native`.

### Cómo comprobarlo

En local (dev, código `gym-dev`):

```bash
# Registro con código incorrecto → 403
curl -i -X POST localhost:8080/api/workout-service/auth/register -H 'Content-Type: application/json' \
  -d '{"email":"a@a.com","password":"12345678","displayName":"A","inviteCode":"malo"}'

# 11 logins seguidos con contraseña mala → los 10 primeros 401, el 11.º 429 con Retry-After
for i in $(seq 11); do
  curl -s -o /dev/null -w "%{http_code} %header{retry-after}\n" -X POST \
    localhost:8080/api/workout-service/auth/login -H 'Content-Type: application/json' \
    -d '{"email":"a@a.com","password":"mala1234"}'
done
```

En producción, para comprobar que se usa la IP real y no la de Caddy: agota el límite desde la wifi y
prueba desde los datos del móvil (otra IP). Desde el móvil el login tiene que seguir funcionando.

Tests: `SecurityIntegrationTest` (403, 429, IPs independientes), `AuthRateLimiterTest` e `InviteCodeValidatorTest`.

---

## 13. Qué viene después

- **`progress-service`** validará los tokens solo con la clave pública (ADR-0005).
- **Gateway**: también validará el JWT, y CORS pasará de `workout-service` al gateway (ADR-0006).

## Referencias

- Spring Security → *Servlet Applications → Architecture* (filtros, `DelegatingFilterProxy`, `SecurityFilterChain`)
- *Authentication → Password Storage* (`DelegatingPasswordEncoder`, BCrypt)
- *Authorization → Handling Security Exceptions* (`ExceptionTranslationFilter`, entry point, access denied)
- *Authorization → Method Security* (`@EnableMethodSecurity`, `@PreAuthorize`)
- *Testing → Servlet* (`jwt()`, `@WithMockUser`)
- Bucket4j → *Basic usage* y el concepto de *bandwidth* (capacidad + recarga)
- Spring Boot → *Running Behind a Front-end Proxy Server* (`server.forward-headers-strategy`)
- OWASP API Security Top 10 → *API4: Unrestricted Resource Consumption*
