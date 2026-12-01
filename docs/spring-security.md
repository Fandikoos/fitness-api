# Spring Security en workout-service

Guía de cómo está montada la seguridad del servicio y por qué. Pensada para volver a ella
cuando se te haya olvidado algo: cada sección se puede leer por separado.

> **Estado actual:** autenticación con **HTTP Basic** (usuario y contraseña en cada petición).
> Es un paso intermedio a propósito: la siguiente tarjeta lo sustituye por **JWT**.
> Los programas y sesiones todavía **no tienen dueño** (cualquier usuario autenticado ve todo).

---

## 1. Conceptos clave

### Autenticación vs autorización

| | Pregunta | Ejemplo | Si falla |
|---|---|---|---|
| **Autenticación** | ¿Quién eres? | Comprobar email + contraseña | **401** Unauthorized |
| **Autorización** | ¿Qué puedes hacer? | ¿Este programa es tuyo? ¿Eres ADMIN? | **403** Forbidden |

El nombre "401 Unauthorized" es engañoso: en realidad significa **"no autenticado"**
(no sé quién eres). El 403 es el de "sé quién eres, pero no tienes permiso".

Ahora mismo el servicio solo hace **autenticación**. La autorización (dueño de los datos,
roles) llegará en tarjetas posteriores.

### HTTP Basic

El cliente envía en **cada** petición:

```
Authorization: Basic ZGFuaUBhLmNvbToxMjM0NTY3OA==
                     └───── base64("dani@a.com:12345678")
```

- **Base64 no es cifrado**: se decodifica en un segundo (`echo ZGFu... | base64 -d`).
  Por eso Basic solo es aceptable **sobre HTTPS**.
- No hay endpoint de "login": no hace falta, las credenciales viajan siempre.
- Desventaja: la contraseña viaja en cada petición y el cliente tiene que guardarla.
  Es una de las razones para pasar a JWT.

### Stateless

Con `SessionCreationPolicy.STATELESS` el servidor **no guarda sesión** (no hay `HttpSession`
ni cookie `JSESSIONID`). Cada petición se autentica por sí sola con su cabecera.

- ✅ Encaja con REST: cualquier instancia del servicio puede atender cualquier petición.
- ✅ Es el modelo que usaremos con JWT.
- ⚠️ El servidor "olvida" al usuario entre peticiones: el cliente debe reenviar las credenciales siempre.

### CSRF (y por qué está desactivado)

CSRF (Cross-Site Request Forgery) explota credenciales que **el navegador adjunta automáticamente**:
una web maliciosa hace un `POST` a tu API y el navegador añade tus credenciales sin que tú lo sepas.

El navegador adjunta solo dos tipos de credenciales:
1. **Cookies** (la sesión `JSESSIONID`, o un token guardado en cookie).
2. **Credenciales Basic** que el usuario escribió en la **ventana nativa de login** del navegador.
   Esa ventana aparece cuando el servidor responde 401 con la cabecera `WWW-Authenticate: Basic`.
   A partir de ahí el navegador las guarda y las **reenvía solo** en cada petición a ese origen, igual que una cookie.

Aquí no se da ninguno de los dos casos:
- No hay cookies (`STATELESS`).
- El 401 se responde **sin** `WWW-Authenticate` (`HttpStatusEntryPoint`, ver sección 3), así que el navegador
  nunca muestra su ventana ni guarda credenciales.

La cabecera `Authorization` solo la pone el código del frontend (Angular, Swagger) **explícitamente**, y una
web maliciosa no puede hacerlo por ti. Por eso CSRF se puede desactivar.

> ⚠️ **Las dos condiciones van juntas.** Si se vuelve al `BasicAuthenticationEntryPoint` por defecto
> (con `WWW-Authenticate`) o el token se guarda en una **cookie**, hay que volver a activar CSRF.

> 🔎 **CodeQL** (`java/spring-disabled-csrf-protection`) marca **cualquier** `csrf().disable()`, sin mirar
> cómo se autentica la app. En este proyecto es un falso positivo revisado y descartado en GitHub con esta justificación.
> Ojo: el primer comentario del código decía que el navegador "nunca" añade `Authorization` por su cuenta, y era
> **falso con HTTP Basic** (por la ventana nativa). El aviso de CodeQL sirvió para detectarlo y corregirlo.

### CORS y el preflight

El navegador bloquea las peticiones de un origen (`localhost:4200`) a otro (`localhost:8080`)
salvo que el servidor lo permita con cabeceras CORS.

Antes de un `POST`/`PUT` con cabeceras propias (como `Authorization`), el navegador envía
una petición **preflight** `OPTIONS` **sin credenciales** para preguntar si está permitido.

```
Navegador                                  API
   │  OPTIONS /programs                     │
   │  Origin: http://localhost:4200         │
   │  Access-Control-Request-Method: POST   │
   │ ─────────────────────────────────────► │   ← SIN Authorization
   │                                        │
   │  200 + Access-Control-Allow-Origin     │
   │ ◄───────────────────────────────────── │
   │                                        │
   │  POST /programs + Authorization        │
   │ ─────────────────────────────────────► │
```

Si Spring Security exigiera autenticación al `OPTIONS`, respondería 401 y el navegador
mostraría un **error de CORS**, aunque las credenciales fueran correctas. Por eso el
`CorsFilter` va **al principio** de la cadena (ver sección 3).

---

## 2. Piezas del proyecto

| Fichero | Rol |
|---|---|
| `config/SecurityConfig.java` | Define la `SecurityFilterChain` (reglas) y el bean `PasswordEncoder` |
| `config/CorsConfig.java` | Bean `CorsConfigurationSource` que usa el `CorsFilter` |
| `config/OpenApiConfig.java` | Esquema `basicAuth` → botón **Authorize** en Swagger UI |
| `security/SecurityUser.java` | Adaptador `UserEntity` → `UserDetails` |
| `security/UserDetailsServiceImpl.java` | Carga el usuario por email para Spring Security |
| `entity/UserEntity.java` | Usuario en BD (tabla `users`, migración `V9__users.sql`) |
| `enums/Role.java` | `USER` / `ADMIN` |
| `repository/UserRepository.java` | `findByEmail`, `existsByEmail` |
| `util/EmailUtils.java` | Normaliza el email (`trim` + minúsculas) en registro **y** login |
| `validation/UserValidator.java` | Regla de negocio: email no duplicado (→ 409) |
| `service/AuthService(Impl).java` | Registro: valida, hashea, asigna rol y guarda |
| `controller/AuthController.java` | `POST /api/workout-service/auth/register` |

### Por qué `UserEntity` NO implementa `UserDetails`

Spring Security trabaja con la interfaz `UserDetails` (`getUsername`, `getPassword`,
`getAuthorities`...). La opción rápida sería que la entidad la implementara, pero
acoplaría el dominio al framework de seguridad.

En su lugar se usa el **patrón Adapter**: `SecurityUser` envuelve la entidad y traduce.

```
UserEntity (dominio)            SecurityUser (adaptador)          Spring Security
─────────────────────           ────────────────────────          ───────────────
email            ───────────►   getUsername()          ───────►   "dani@a.com"
passwordHash     ───────────►   getPassword()          ───────►   "{bcrypt}$2a$10$..."
role = USER      ───────────►   getAuthorities()       ───────►   [ROLE_USER]
id               ───────────►   getId()  (extra nuestro)
```

Si mañana cambia el mecanismo de autenticación, la entidad no se toca.

### Roles y el prefijo `ROLE_`

Spring Security representa permisos como **authorities** (strings). Por convención, un
**rol** es una authority con el prefijo `ROLE_`:

- `hasRole("ADMIN")` busca la authority `"ROLE_ADMIN"` (añade el prefijo solo).
- `hasAuthority("ROLE_ADMIN")` busca el string exacto.

Por eso `SecurityUser.getAuthorities()` devuelve `"ROLE_" + role.name()`.

---

## 3. La cadena de filtros (`SecurityFilterChain`)

Antes de llegar a tu controller, toda petición atraviesa una fila de **filtros** de Spring
Security. Cada uno hace una cosa; si uno rechaza la petición, **el controller ni se entera**.

```
                         ┌────────────────── Spring Security ───────────────────┐
Petición HTTP ──► Tomcat ──► DelegatingFilterProxy ──► FilterChainProxy          │
                         │     │                                                 │
                         │     ▼                                                 │
                         │   CorsFilter                  ← responde el preflight │
                         │     ▼                                                 │
                         │   BasicAuthenticationFilter   ← lee Authorization     │
                         │     ▼                                                 │
                         │   ExceptionTranslationFilter  ← convierte en 401/403  │
                         │     ▼                                                 │
                         │   AuthorizationFilter         ← ¿ruta pública?        │
                         └─────┼───────────────────────────────────────────────┘
                               ▼
                         DispatcherServlet ──► @RestController ──► Service ──► Repository
```

- **`DelegatingFilterProxy`**: filtro normal de Servlet que Tomcat conoce. Solo delega en un bean de Spring.
- **`FilterChainProxy`**: elige qué `SecurityFilterChain` aplica a la petición y ejecuta sus filtros.
- **Nuestra `SecurityFilterChain`**: la que definimos en `SecurityConfig`.

> 💡 Para ver la lista real de filtros activos, sube el nivel de log en `application-dev.properties`:
> `logging.level.org.springframework.security=TRACE`. Al arrancar verás `Will secure any request with filters: [...]`
> y, en cada petición, líneas `Invoking BasicAuthenticationFilter (7/12)` con el filtro que se ejecuta en cada momento
> (el número exacto depende de la configuración). Recuerda quitarlo después: es muy ruidoso.

### La configuración, línea a línea

```java
http
    .cors(Customizer.withDefaults())       // 1. CorsFilter con el bean de CorsConfig
    .csrf(AbstractHttpConfigurer::disable) // 2. sin cookies ni ventana Basic → CSRF no aplica
    .sessionManagement(s -> s.sessionCreationPolicy(STATELESS)) // 3. sin sesión
    .authorizeHttpRequests(auth -> auth    // 4. reglas, gana la PRIMERA que encaja
        .requestMatchers(PUBLIC_PATHS).permitAll()
        .anyRequest().authenticated())     //    anyRequest() SIEMPRE al final
    .httpBasic(basic -> basic              // 5. activa BasicAuthenticationFilter
        .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
    .build();
```

### El `AuthenticationEntryPoint`: por qué el 401 va "pelado"

El **entry point** es la pieza que escribe la respuesta cuando hace falta autenticarse.

| Entry point | Respuesta | Efecto en el navegador |
|---|---|---|
| `BasicAuthenticationEntryPoint` (por defecto) | 401 + `WWW-Authenticate: Basic realm="Realm"` | Muestra su **ventana nativa de login**, guarda las credenciales y las reenvía solo → riesgo de CSRF |
| `HttpStatusEntryPoint(UNAUTHORIZED)` (**el nuestro**) | 401 sin cabeceras ni cuerpo | No hace nada. El frontend decide qué hacer (mostrar su formulario de login) |

Configurándolo en `httpBasic()` se aplica en los **dos caminos** del 401 (verificado en
`HttpBasicConfigurer` de Spring Security 7.1.3):
- **Credenciales incorrectas**: lo usa el propio `BasicAuthenticationFilter`.
- **Petición sin credenciales**: `httpBasic()` también lo registra como entry point del `ExceptionTranslationFilter`.

Es la forma habitual de usar Basic desde una SPA: además de cerrar la puerta a CSRF, evita que
la ventana del navegador aparezca encima de la app de Angular o de Swagger UI.

### Rutas públicas (`PUBLIC_PATHS`)

| Ruta | Por qué es pública |
|---|---|
| `/api/workout-service/auth/**` | Para registrarte no puedes estar ya autenticado |
| `/swagger-ui.html`, `/swagger-ui/**`, `/v3/api-docs/**` | Documentación del API |
| `/actuator/health` | Health check para Docker / balanceador |
| `/error` | Si algo falla fuera del `GlobalExceptionHandler`, Spring reenvía a `/error`. Si estuviera protegido verías un **401 que tapa el error real** |

---

## 4. Flujo de una petición autenticada (login con HTTP Basic)

`GET /api/workout-service/programs` con `Authorization: Basic base64(dani@a.com:12345678)`

```
BasicAuthenticationFilter
  │ 1. Decodifica la cabecera → username "dani@a.com", password "12345678"
  │ 2. Crea un UsernamePasswordAuthenticationToken (aún NO autenticado)
  ▼
AuthenticationManager (ProviderManager)
  │ 3. Busca un AuthenticationProvider que sepa tratar ese token
  ▼
DaoAuthenticationProvider
  │ 4. userDetailsService.loadUserByUsername("dani@a.com")
  │       └─► UserDetailsServiceImpl                       ◄── NUESTRO CÓDIGO
  │             ├─ EmailUtils.normalize(...)
  │             ├─ userRepository.findByEmail(...)
  │             └─ new SecurityUser(entity)   (o UsernameNotFoundException)
  │
  │ 5. passwordEncoder.matches("12345678", securityUser.getPassword())
  │       └─► DelegatingPasswordEncoder                     ◄── NUESTRO BEAN
  │             lee "{bcrypt}" → BCryptPasswordEncoder.matches(...)
  ▼
  ✅ OK → token autenticado guardado en el SecurityContextHolder
  ❌ KO → BadCredentialsException → 401 (sin WWW-Authenticate, ver sección 3)
  ▼
AuthorizationFilter
  │ 6. ¿La ruta exige autenticación? Sí, y el usuario lo está → pasa
  ▼
ProgramController
```

**Nuestro código solo interviene en dos puntos**: *cómo encontrar al usuario*
(`UserDetailsServiceImpl`) y *cómo comparar contraseñas* (`PasswordEncoder`).
Todo lo demás lo pone Spring.

### El `SecurityContextHolder`

Cuando la autenticación tiene éxito, Spring guarda el usuario en el `SecurityContextHolder`
(ligado al hilo de la petición). Desde cualquier capa se puede recuperar:

```java
// En un controller (forma recomendada):
public ResponseEntity<?> algo(@AuthenticationPrincipal SecurityUser user) {
    Long userId = user.getId();
}
```

Esto será la base de la tarjeta "Asociar programas y sesiones a cada usuario".
Con `STATELESS`, el contexto se vacía al acabar cada petición.

### Protección contra enumeración de usuarios

Si el email **no existe**, `DaoAuthenticationProvider` devuelve **el mismo 401** que con
contraseña incorrecta, y además ejecuta un BCrypt "falso" para que el **tiempo de respuesta**
no delate si el email está registrado. Por eso el mensaje de `UsernameNotFoundException`
nunca llega al cliente.

> ⚠️ El registro sí revela si un email existe (409). Es un compromiso habitual por usabilidad.

---

## 5. Flujo del registro

`POST /api/workout-service/auth/register` con `{"email", "password", "displayName"}`

```
Cadena de filtros → ruta en PUBLIC_PATHS → permitAll() → pasa sin credenciales
  ▼
AuthController
  │ @Valid sobre RegisterRequest
  │   ├─ @Email, @NotBlank, @Size(max=255)
  │   └─ password @Size(min=8, max=72)        ✗ → 400 (MethodArgumentNotValidException)
  ▼
AuthServiceImpl.register()
  │ 1. email = EmailUtils.normalize(request.email())     "Dani@A.com" → "dani@a.com"
  │ 2. userValidator.validateForRegister(email)          ✗ → ConflictException → 409
  │ 3. user = userMapper.toEntity(request)               solo copia displayName
  │ 4. user.setEmail(email)
  │ 5. user.setPasswordHash(passwordEncoder.encode(pass))  → "{bcrypt}$2a$10$..."
  │ 6. user.setRole(Role.USER)                            NUNCA desde el request
  │ 7. userRepository.save(user)
  ▼
201 Created + UserResponse   (sin passwordHash)
```

### Decisiones del registro

- **El rol lo pone el servidor**: si viniera en el request, cualquiera se registraría como `ADMIN`.
  Los `ADMIN` se crean por migración Flyway o SQL directo.
- **El mapper ignora email, passwordHash y role**: deja claro qué datos confiamos al cliente (solo `displayName`).
- **El email se normaliza en registro Y login** (`EmailUtils`). Si solo fuera en uno, `Dani@A.com` no encontraría a `dani@a.com`.
  Se usa `toLowerCase(Locale.ROOT)`: sin locale, en turco `I` → `ı` y la comparación se rompe.
- **`@Email` valida antes de normalizar**: un email con espacios alrededor da 400.
- **Condición de carrera**: dos registros simultáneos del mismo email pueden pasar ambos el
  `existsByEmail`. La constraint `uk_users_email` frena el segundo con
  `DataIntegrityViolationException`, que `GlobalExceptionHandler` traduce también a 409.
  **El check da el mensaje claro; la constraint es la garantía real.**
- **Se loguea el id, no el email**: evita datos personales en los logs.

---

## 6. Contraseñas: hash, BCrypt y `DelegatingPasswordEncoder`

### Por qué hash y no cifrado

- **Cifrar** es reversible (con la clave se recupera la contraseña). Si roban la BD y la clave, lo tienen todo.
- **Hashear** es de un solo sentido. Para comprobar un login se hashea lo recibido y se compara.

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
- El **coste** va dentro del hash: se puede subir en el futuro sin romper los hashes antiguos.

### `DelegatingPasswordEncoder` (el que usamos)

`PasswordEncoderFactories.createDelegatingPasswordEncoder()` tiene un mapa
`{id → encoder}` (`bcrypt`, `argon2`, `pbkdf2`, `scrypt`, `noop`...) y uno por defecto (`bcrypt`).

- `encode()` → usa el por defecto y añade el prefijo `{bcrypt}`.
- `matches()` → lee el prefijo y delega en el encoder correspondiente.

**Ventaja:** permite cambiar de algoritmo (p. ej. a Argon2) sin romper a los usuarios
existentes. Los hashes `{bcrypt}` siguen validando, los nuevos se guardan como `{argon2}`.
Con `upgradeEncoding()` + `UserDetailsPasswordService` se pueden rehashear al hacer login.

**Pegas:**
- Un hash **sin prefijo** falla: `There is no password encoder mapped for the id 'null'`.
  Ojo al insertar usuarios a mano (seed o migración SQL): el hash debe llevar `{bcrypt}`.
- `{noop}password` guarda la contraseña **en claro**. Solo para ejemplos/tests, nunca en datos reales.

### El límite de 72 bytes

BCrypt solo usa los primeros **72 bytes** de la contraseña. En Spring Security 7, `BCrypt.hashpw`
lanza `IllegalArgumentException("password cannot be more than 72 bytes")` al **codificar** una más
larga (sin validación, sería un 500 en el registro). Por eso `RegisterRequest` limita a
`@Size(max = 72)` para devolver un 400 claro. Son **bytes, no caracteres**: una `ñ` ocupa 2 en UTF-8.
Al **comprobar** (`matches`) no se lanza la excepción: una contraseña larga en el login simplemente da 401.

---

## 7. CORS integrado en Spring Security

**Antes:** `CorsConfig` era un `WebMvcConfigurer` → CORS se aplicaba en el `DispatcherServlet`,
**después** de la cadena de seguridad. El preflight moría con 401 antes de llegar.

**Ahora:** `CorsConfig` expone un bean `CorsConfigurationSource`. `.cors(withDefaults())` en
`SecurityConfig` lo detecta y lo aplica en el `CorsFilter`, **al principio** de la cadena.

- El origen permitido viene de `app.cors.allowed-origins` (perfil dev: `localhost:4200`; prod: `CORS_ORIGIN`).
- **`allowCredentials` está desactivado**: solo hace falta cuando el navegador debe enviar
  **cookies** entre dominios. La cabecera `Authorization` la añade el frontend explícitamente.

---

## 8. Swagger UI con autenticación

`OpenApiConfig` declara un `SecurityScheme` de tipo HTTP `basic` llamado `basicAuth` y lo
añade como requisito global. Resultado:

1. Aparece el botón **Authorize** → introduces email y contraseña.
2. Swagger añade `Authorization: Basic ...` a todas las peticiones.
3. `POST /auth/register` lleva `@SecurityRequirements` **vacío**, que anula el requisito global → se muestra sin candado.

> Los endpoints de Swagger (`/swagger-ui/**`, `/v3/api-docs/**`) son públicos: puedes
> ver la documentación sin autenticarte, pero probar endpoints protegidos requiere Authorize.

---

## 9. Respuestas HTTP de seguridad

| Situación | Código | Quién responde |
|---|---|---|
| Sin cabecera `Authorization` en ruta protegida | **401** (sin cuerpo ni `WWW-Authenticate`) | `ExceptionTranslationFilter` → `HttpStatusEntryPoint` |
| Email inexistente o contraseña incorrecta | **401** (el mismo) | `BasicAuthenticationFilter` → `HttpStatusEntryPoint` |
| Autenticado pero sin permiso (cuando haya roles) | **403** | `ExceptionTranslationFilter` → `AccessDeniedHandler` |
| Registro con datos inválidos | **400** | `GlobalExceptionHandler` |
| Registro con email existente | **409** | `GlobalExceptionHandler` |

> ⚠️ Los **401/403 no tienen el formato `ErrorResponse`**: los generan los filtros **antes**
> del `DispatcherServlet`, así que el `GlobalExceptionHandler` (`@RestControllerAdvice`) no
> se entera. Para unificarlos habría que implementar un `AuthenticationEntryPoint` y un
> `AccessDeniedHandler` propios. Pendiente para cuando llegue JWT.

### La ventana de login del navegador (y por qué la desactivamos)

Con el entry point por defecto, el 401 incluye `WWW-Authenticate: Basic`. Al ver esa cabecera el
navegador muestra su **ventana nativa de usuario/contraseña** y después **reenvía esas credenciales
automáticamente** en cada petición a ese origen, hasta que se cierra el navegador. Eso es justo lo que
permite un ataque CSRF (sección 1).

Por eso usamos `HttpStatusEntryPoint`: el 401 sale sin esa cabecera y la ventana **no aparece nunca**.
Si abres `http://localhost:8080/api/workout-service/programs` directamente en el navegador, verás un 401
en blanco en vez de la ventana de login: es lo esperado.

**Pregunta de la tarjeta: ¿por qué con `STATELESS` hay que volver a autenticarse al recargar
Swagger?** Swagger guarda lo introducido en "Authorize" solo en la memoria de la página: al recargar
se pierde. Como el servidor no tiene sesión (no hay `JSESSIONID` que lo recuerde), la siguiente
petición llega sin credenciales → 401 → hay que pulsar Authorize otra vez. Con sesión (`STATEFUL`)
la cookie mantendría al usuario autenticado.

---

## 10. Testing

| Test | Tipo | Qué cubre |
|---|---|---|
| `AuthServiceImplTest` | Unitario (Mockito) | Qué se guarda: email normalizado, hash, rol USER. Sin `save` si hay 409 |
| `UserValidatorTest` | Unitario (Mockito) | Email libre / duplicado |
| `UserDetailsServiceImplTest` | Unitario (Mockito) | Traducción a `UserDetails`, normalización, `UsernameNotFoundException` |
| `SecurityIntegrationTest` | Integración (`@SpringBootTest` + MockMvc + Testcontainers) | Cadena de filtros real: 401/200, registro 201/409/400, hash `{bcrypt}`, preflight CORS |

Herramientas de `spring-security-test`:

```java
// Usuario autenticado "falso" en el SecurityContext, sin pasar por login ni BD.
// Útil para probar "un usuario autenticado puede entrar".
@WithMockUser
@Test void should_return200_when_userIsAuthenticated() { ... }

// Añade la cabecera Authorization: Basic ... como haría un cliente real.
// Pasa por UserDetailsServiceImpl + BCrypt de verdad.
mockMvc.perform(get(url).with(httpBasic("dani@a.com", "12345678")))
```

`@Transactional` en la clase de integración hace rollback tras cada test (MockMvc corre en el
mismo hilo), así que cada test empieza con la tabla `users` vacía.

---

## 11. Probar a mano

```bash
# Sin credenciales → 401
curl -i http://localhost:8080/api/workout-service/programs

# Registro → 201 (repetirlo → 409)
curl -i -X POST http://localhost:8080/api/workout-service/auth/register \
  -H "Content-Type: application/json" \
  -d '{"email":"dani@a.com","password":"12345678","displayName":"Dani"}'

# Con credenciales → 200 (curl -u construye la cabecera Basic)
curl -i -u dani@a.com:12345678 http://localhost:8080/api/workout-service/programs

# Contraseña incorrecta → 401
curl -i -u dani@a.com:incorrecta http://localhost:8080/api/workout-service/programs
```

En la BD: `SELECT email, password_hash FROM users;` → el hash empieza por `{bcrypt}$2a$10$`.

---

## 12. Recorrido depurando

Qué ocurre por dentro en cada punto, contrastado con el código fuente de **Spring Security 7.1.3**
(la versión del proyecto). Si quieres verlo tú mismo: en IntelliJ, `Ctrl+N` → nombre de la clase →
breakpoint en el método → arranca en modo Debug → lanza el `curl`.

### Cómo reproducirlo

```bash
# Caso feliz
curl -i -u dani@a.com:12345678 http://localhost:8080/api/workout-service/programs
# Contraseña mala
curl -i -u dani@a.com:incorrecta http://localhost:8080/api/workout-service/programs
# Usuario inexistente
curl -i -u nadie@a.com:12345678 http://localhost:8080/api/workout-service/programs
# Sin credenciales
curl -i http://localhost:8080/api/workout-service/programs
```

### Breakpoint 1 — `BasicAuthenticationFilter.doFilterInternal`

Es el primer punto donde Spring Security "mira" las credenciales. Lo que hace, en orden:

```java
Authentication authRequest = this.authenticationConverter.convert(request);   // (a)
if (authRequest == null) { chain.doFilter(request, response); return; }       // (b)
if (authenticationIsRequired(username)) {                                     // (c)
    Authentication authResult = this.authenticationManager.authenticate(authRequest); // (d)
    SecurityContext context = ...createEmptyContext();
    context.setAuthentication(authResult);                                     // (e)
    this.securityContextHolderStrategy.setContext(context);
}
...
catch (AuthenticationException ex) {
    this.authenticationEntryPoint.commence(request, response, ex);             // (f)
    return;
}
chain.doFilter(request, response);                                             // (g)
```

- **(a)** `BasicAuthenticationConverter.convert()` lee la cabecera `Authorization`, comprueba que empieza
  por `Basic`, decodifica el Base64 y **parte por el primer `:`**. Devuelve un
  `UsernamePasswordAuthenticationToken` **no autenticado** (`authenticated = false`) con
  `principal = "dani@a.com"` y `credentials = "12345678"`.
  - Si inspeccionas `authRequest` verás la contraseña **en claro** en memoria. Es inevitable:
    hay que tenerla para compararla. Más adelante se borra (ver breakpoint 3).
  - Consecuencia de partir por el primer `:`: el email no puede contener `:`, la contraseña sí.
- **(b) Sin cabecera**: el filtro **no rechaza nada**, simplemente deja pasar (`chain.doFilter`).
  El 401 lo produce más adelante otro filtro:
  1. `AnonymousAuthenticationFilter` mete un usuario "anónimo" en el contexto.
  2. `AuthorizationFilter` ve que la ruta exige `authenticated()` y el usuario es anónimo → lanza `AccessDeniedException`.
  3. `ExceptionTranslationFilter` la captura, ve que el usuario es anónimo y, en vez de un 403,
     la convierte en `InsufficientAuthenticationException` → llama a nuestro `HttpStatusEntryPoint` → **401**.
  
  👉 Por eso un anónimo recibe **401** (no sé quién eres) y no 403: Spring distingue "no autenticado" de "sin permiso".
- **(c)** `authenticationIsRequired` evita reautenticar si ya hay un usuario autenticado con ese nombre
  en el contexto. Con `STATELESS` el contexto siempre empieza vacío, así que **siempre es `true`**:
  cada petición se autentica desde cero (y paga el coste de BCrypt).
- **(d)** Delega en el `AuthenticationManager`. Aquí empieza el breakpoint 2.
- **(e) Éxito**: guarda el resultado en el `SecurityContextHolder` (ligado al hilo de la petición).
  Desde aquí cualquier capa puede saber quién es el usuario.
- **(f) Fallo** (contraseña mala o usuario inexistente): el **propio filtro** responde el 401
  llamando a `authenticationEntryPoint.commence`. En nuestro caso es el `HttpStatusEntryPoint`, que solo pone
  el status 401 (el `BasicAuthenticationEntryPoint` por defecto añadiría además `WWW-Authenticate: Basic realm="Realm"`).
  Hace `return`: **la petición nunca llega al controller** ni a los demás filtros.
- **(g)** La petición continúa hacia `AuthorizationFilter` y, si pasa, al `DispatcherServlet`.

### Breakpoint 2 — `UserDetailsServiceImpl.loadUserByUsername` (nuestro código)

Llega `username = "dani@a.com"`, tal cual lo escribió el cliente (por eso normalizamos aquí).
Mirando el **stack trace** (panel *Frames* en IntelliJ), de abajo arriba verás aproximadamente:

```
UserDetailsServiceImpl.loadUserByUsername        ← nuestro código
DaoAuthenticationProvider.retrieveUser
AbstractUserDetailsAuthenticationProvider.authenticate
ProviderManager.authenticate                      ← "padre" global, que tiene el DaoAuthenticationProvider
ProviderManager.authenticate                      ← el de la cadena; no sabe tratar el token y delega en su padre
BasicAuthenticationFilter.doFilterInternal
... (más filtros de seguridad)
FilterChainProxy.doFilterInternal
DelegatingFilterProxy...                          ← el puente entre Tomcat y Spring
... (Tomcat)
```

Lo que pasa en esas capas:

- **`ProviderManager`** (la implementación de `AuthenticationManager`) recorre su lista de
  `AuthenticationProvider` y pregunta a cada uno `supports(token)`. El que sabe tratar un
  `UsernamePasswordAuthenticationToken` es el `DaoAuthenticationProvider`.
  Es normal ver **dos** `ProviderManager`: el de la cadena delega en un "padre" global
  donde Spring Boot registró el `DaoAuthenticationProvider` al detectar nuestro bean `UserDetailsService`.
- **`DaoAuthenticationProvider`** = "Data Access Object": el proveedor que autentica contra
  un almacén de usuarios (nuestra BD, a través de `UserDetailsService`).
- **`DaoAuthenticationProvider.retrieveUser`**, justo antes de llamarnos, ejecuta
  `prepareTimingAttackProtection()`: la primera vez, hashea con BCrypt la cadena fija
  `"userNotFoundPassword"` y la guarda. Se usa en el caso "usuario no existe" (ver abajo).

**Si el usuario no existe** (`curl -u nadie@a.com:...`):
1. Nuestro código lanza `UsernameNotFoundException`.
2. `retrieveUser` la captura y llama a `mitigateAgainstTimingAttack`: ejecuta un `matches()` de BCrypt
   contra el hash falso de antes. **No sirve para nada salvo gastar el mismo tiempo** que un login real,
   para que un atacante no pueda adivinar qué emails existen midiendo lo que tarda la respuesta.
3. `AbstractUserDetailsAuthenticationProvider.authenticate` la captura y, como `hideUserNotFoundExceptions = true`
   por defecto, la **sustituye por `BadCredentialsException("Bad credentials")`**.
4. Vuelve al breakpoint 1 (f) → 401 idéntico al de contraseña incorrecta.

### Breakpoint 3 — `DaoAuthenticationProvider.additionalAuthenticationChecks`

Aquí se comprueba la contraseña:

```java
if (!this.passwordEncoder.get().matches(presentedPassword, userDetails.getPassword())) {
    throw new BadCredentialsException("Bad credentials");
}
```

- `presentedPassword` = `"12345678"` (lo que vino en la cabecera).
- `userDetails.getPassword()` = `"{bcrypt}$2a$10$..."` → nuestro `SecurityUser.getPassword()` devolviendo el hash.
- Si entras (`F7`) en `matches` verás el recorrido de la sección 6:
  `DelegatingPasswordEncoder.matches` → extrae `bcrypt` del prefijo → `BCryptPasswordEncoder.matches` →
  `BCrypt.checkpw`, que **vuelve a hashear** `"12345678"` con la sal y el coste sacados del hash
  guardado y compara el resultado. Esta línea es la que tarda (~decenas de ms con coste 10): es la lentitud deliberada.

Antes de esto, `preAuthenticationChecks` comprueba `isAccountNonLocked`, `isEnabled` e `isAccountNonExpired`,
y después `postAuthenticationChecks` comprueba `isCredentialsNonExpired`. En `SecurityUser` no los
sobrescribimos, así que valen `true` por defecto y siempre pasan.

**Al terminar con éxito:**
- `DaoAuthenticationProvider.createSuccessAuthentication` pregunta `upgradeEncoding(hash)`: si el hash usara
  un algoritmo o coste antiguo, aquí se podría rehashear (necesitaría un `UserDetailsPasswordService`, que no tenemos).
- Crea un **nuevo** `UsernamePasswordAuthenticationToken`, esta vez **autenticado**, con
  `principal = SecurityUser` (el objeto que devolvimos) y las authorities `[ROLE_USER]`.
- De vuelta en `ProviderManager.authenticate`, como `eraseCredentialsAfterAuthentication = true`,
  llama a `eraseCredentials()`: **la contraseña en claro se borra** del token (`credentials = null`)
  para que no se quede en memoria ni acabe en un log.

### Breakpoint 4 — `ProgramController.findAll`

Evalúa (`Alt+F8`) `SecurityContextHolder.getContext().getAuthentication()`:

```
UsernamePasswordAuthenticationToken
├── principal     = SecurityUser          ← nuestro adaptador, con el UserEntity dentro
├── credentials   = null                  ← borradas por eraseCredentials()
├── authorities   = [ROLE_USER]           ← de SecurityUser.getAuthorities()
├── authenticated = true
└── details       = WebAuthenticationDetails (IP remota)
```

- El `principal` es **exactamente el objeto** que devolvió `loadUserByUsername`. Por eso, en la tarjeta de
  "asociar datos a cada usuario", `@AuthenticationPrincipal SecurityUser user` nos dará `user.getId()`
  **sin volver a consultar la BD**.
- ⚠️ **Ojo en los tests**: con `@WithMockUser` el `principal` **no** es un `SecurityUser`, sino un
  `org.springframework.security.core.userdetails.User` genérico. Si un controller pide
  `@AuthenticationPrincipal SecurityUser`, en ese test llegará `null`. Para entonces necesitaremos
  `@WithUserDetails` (que carga el usuario real con nuestro `UserDetailsService`) o un `@WithSecurityContext` propio.
- Con `STATELESS`, al acabar la petición el contexto se limpia: la siguiente vuelve a empezar desde el breakpoint 1.

### Breakpoint 5 — Contraseña incorrecta: ¿dónde se corta?

1. Breakpoint 1 → 2 → 3: llega hasta `additionalAuthenticationChecks`, y `matches` devuelve `false`.
2. Se lanza `BadCredentialsException` y sube por la pila: `ProviderManager` → `BasicAuthenticationFilter`.
3. En el `catch` de `doFilterInternal`: `clearContext()` → `HttpStatusEntryPoint.commence` → **401**.
4. `return`: **el breakpoint 4 (controller) nunca se alcanza.** Tampoco se ejecutan `AuthorizationFilter`
   ni el `ExceptionTranslationFilter`: el 401 lo pone directamente el filtro de Basic.

### Resumen: quién produce cada 401

| Caso | Dónde se decide | Quién escribe el 401 |
|---|---|---|
| Sin cabecera `Authorization` | `AuthorizationFilter` (usuario anónimo) | `ExceptionTranslationFilter` → `HttpStatusEntryPoint` |
| Contraseña incorrecta | `DaoAuthenticationProvider.additionalAuthenticationChecks` | `BasicAuthenticationFilter` → `HttpStatusEntryPoint` |
| Usuario inexistente | `UserDetailsServiceImpl` → convertido en `BadCredentialsException` | `BasicAuthenticationFilter` → `HttpStatusEntryPoint` |
| Cabecera mal formada (Base64 inválido, sin `:`) | `BasicAuthenticationConverter` | `BasicAuthenticationFilter` → `HttpStatusEntryPoint` |

En todos los casos el **entry point** configurado en `httpBasic()` es quien escribe la respuesta. Por eso, para que
los 401 tengan el formato `ErrorResponse`, basta con sustituir **esa** pieza (hoy `HttpStatusEntryPoint`) por un
`AuthenticationEntryPoint` propio que escriba el JSON (y que tampoco añada `WWW-Authenticate`).

---

## 13. Qué viene después

- **JWT** (siguiente tarjeta): `POST /auth/login` devuelve un token firmado. El cliente lo envía como
  `Authorization: Bearer <token>`. Un filtro propio lo valida sin consultar la BD en cada petición.
  Sustituye a `.httpBasic()`.
- **Asociar programas y sesiones a cada usuario**: usar `@AuthenticationPrincipal SecurityUser`
  para obtener el `userId` y filtrar los datos por dueño (autorización → 403/404).
- **Errores de seguridad con `ErrorResponse`**: `AuthenticationEntryPoint` y `AccessDeniedHandler` propios.

## Referencias

- Spring Security → *Servlet Applications → Architecture* (filtros, `DelegatingFilterProxy`, `SecurityFilterChain`)
- *Authentication → Username/Password → Basic*
- *Authentication → Password Storage* (`DelegatingPasswordEncoder`, BCrypt)
- *Testing → Servlet* (`@WithMockUser`, `httpBasic()`)
