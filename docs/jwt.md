# JWT en workout-service

Cómo funciona el login con token y por qué está montado así. Complementa a
[`spring-security.md`](spring-security.md), que cubre lo general (cadena de filtros, 401/403,
contraseñas, CORS, CSRF). Cada sección se puede leer por separado.

> **Estado actual:** `POST /auth/login` devuelve un JWT firmado con **RS256** que caduca en **1 h**.
> El resto de endpoints exigen `Authorization: Bearer <token>`. Sin refresh tokens (ver sección 12).

---

## 1. El problema: por qué JWT

Antes, con HTTP Basic, **cada petición** llevaba el email y la contraseña:

```
GET /api/workout-service/programs
Authorization: Basic ZGFuaUBhLmNvbToxMjM0NTY3OA==     ← base64("dani@a.com:12345678")
```

| Problema | Por qué importa |
|---|---|
| El front tiene que **guardar la contraseña** | Si la roban (un XSS, un log), la tienen **para siempre**, y quizá la de otras webs donde la repites |
| Cada petición ejecuta `BCrypt.matches()` | BCrypt es lento a propósito (decenas de ms). Con 20 peticiones por pantalla se nota |
| Cada petición consulta la BD | Carga innecesaria |

**La idea de JWT:** envías la contraseña **una sola vez** y recibes a cambio un "pase" que caduca.

### 🎪 La analogía: la pulsera de un festival

| En el festival | En la API |
|---|---|
| Enseñas tu **entrada y el DNI** en la puerta, una sola vez | `POST /auth/login` con email + contraseña |
| Te ponen una **pulsera** | Recibes un **JWT** |
| Los de seguridad de cada escenario **solo miran la pulsera**, no vuelven a pedirte el DNI ni llaman a la taquilla | Cada petición lleva el token; la API comprueba la firma **sin consultar la BD** |
| La pulsera tiene un **sello** que no se puede imitar | El token tiene una **firma** hecha con la clave privada, que solo tiene el servidor |
| La pulsera es **de un día**: mañana no vale | El token **caduca** (`exp`), en nuestro caso a la hora |
| Si pierdes la pulsera, quien la encuentre entra… **solo hasta que caduque** | Si roban el token, sirve hasta `exp`. Si roban la contraseña, sirve **para siempre** |
| La pulsera dice "VIP" o "General" | El token lleva `roles: ["USER"]` |
| Si alguien escribe "VIP" a mano en su pulsera, el sello no cuadra | Si alguien cambia `USER` por `ADMIN`, la firma no cuadra → 401 |

```
1) POST /auth/login   {"email":"dani@a.com","password":"12345678"}
   ◄── 200 {"accessToken":"eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiIxIi...","expiresAt":"2026-12-02T11:00:00Z"}

2) GET /programs
   Authorization: Bearer eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiIxIi...
   ◄── 200   (sin BCrypt y sin consultar la BD)
```

---

## 2. Qué es un JWT por dentro

Tres trozos en **Base64URL** separados por puntos: `header.payload.firma`.

```
eyJhbGciOiJSUzI1NiJ9 . eyJzdWIiOiIxIiwiZW1haWwiOiJkYW5pQGEuY29tIiwicm9sZXMiOlsiVVNFUiJdLC4uLn0 . 7Xk2…Qw
└────── header ─────┘   └──────────────────────────── payload ─────────────────────────────┘   └ firma ┘
```

Decodificado:

```json
// HEADER: con qué algoritmo se firmó
{ "alg": "RS256" }

// PAYLOAD: los "claims", datos sobre el usuario
{
  "sub":   "1",                // subject: el id del usuario
  "email": "dani@a.com",
  "roles": ["USER"],
  "iat":   1764684800,         // issued at: cuándo se emitió (segundos desde 1970)
  "exp":   1764688400          // expiration: cuándo caduca (iat + 3600 = 1 h)
}

// FIRMA = RSA-SHA256( clave PRIVADA,  datos = header + "." + payload )
```

| Claim | Qué es | Por qué así |
|---|---|---|
| `sub` | Id del usuario | El id no cambia nunca; el email podría cambiar algún día |
| `email` | Email | Comodidad para el front (mostrarlo sin otra petición) |
| `roles` | `["USER"]` sin prefijo `ROLE_` | El token guarda el dato "limpio"; el prefijo lo pone Spring al validar (sección 8). Es una lista aunque hoy solo haya un rol |
| `iat` / `exp` | Emisión / caducidad | El decoder rechaza el token cuando `now > exp` |

> ⚠️ **El payload NO está cifrado, solo codificado.** Cualquiera que tenga el token lo lee:
> pégalo en [jwt.io](https://jwt.io) y lo verás entero. **Nunca** metas nada sensible (ni el hash
> de la contraseña, ni datos personales que no hagan falta).

---

## 3. La firma: por qué no se puede falsificar

Un atacante coge su propio token, cambia `"roles":["USER"]` por `"roles":["ADMIN"]` y lo vuelve a codificar:

```
payload original  →  firmar(privada, …) = 7Xk2…Qw   ← la firma que va en el token
payload editado   →  firmar(privada, …) = pR9a…Lm   ← la firma que DEBERÍA tener
```

No puede calcular la firma nueva porque **no tiene la clave privada**. Deja la vieja, el servidor la
comprueba con la clave pública, no cuadra → **401**. Esto está cubierto por el test
`should_return401_when_tokenPayloadIsTampered`.

### ¿Y si alguien roba una clave?

- **La pública:** no pasa nada. Solo sirve para comprobar firmas, no para crearlas.
- **La privada:** es el peor caso. Puede **fabricar** tokens válidos de **cualquier** usuario, incluido
  uno con `roles: ["ADMIN"]`. Es como robar la máquina que pone los sellos del festival.

**Cómo recuperarse:** generar un par nuevo. Todos los tokens emitidos dejan de valer a la vez y todo el
mundo tiene que volver a hacer login. Después, averiguar cómo se filtró.

---

## 4. Las claves RSA

```properties
# application.properties
app.jwt.private-key=file:${JWT_PRIVATE_KEY_PATH}   # firma
app.jwt.public-key=file:${JWT_PUBLIC_KEY_PATH}     # valida
app.jwt.expiration=1h                              # Duration: 1h, 15m, 30s…
```

Las propiedades son **rutas**, no las claves. El record `JwtProperties` las declara como
`RSAPrivateKey` y `RSAPublicKey`, y Spring Security (`RsaKeyConverters`) lee el PEM y lo convierte.
`file:` indica un fichero del disco; sin ese prefijo, lo buscaría dentro del JAR.

| Requisito | Por qué |
|---|---|
| **2048 bits** como mínimo | Es lo que exige RS256 |
| Privada en **PKCS#8** (`BEGIN PRIVATE KEY`), pública en **X.509** (`BEGIN PUBLIC KEY`) | Son los formatos que lee Spring (ver `setup-prod.md` § 7) |
| **Fuera del repositorio y de la imagen**, también en dev | Con la privada se fabrican tokens de cualquiera |
| **Comprobadas al arrancar** (`@Validated` + tamaño y pareja en `JwtConfig`) | *Fail fast*: si falta una, es corta o no son del mismo par, la app no arranca, en vez de fallar en el login |

Cómo generarlas: `setup-prod.md` § 7 (PC) y `runbook-servidor.md` § 11.10 (servidor). Dónde se
configuran según cómo arranques:

| Arranque | Dónde va |
|---|---|
| IntelliJ (configuración "backend dev") | *Run → Edit Configurations → Environment variables*: `JWT_PRIVATE_KEY_PATH` y `JWT_PUBLIC_KEY_PATH`, mejor con la ruta **absoluta** (la relativa depende del *working directory*) |
| Terminal | Las dos variables, con ruta relativa a `workout-service/` (ver `setup-local.md`) |
| Docker Compose | `JWT_KEYS_DIR` en el `.env` → Compose monta los dos ficheros y pasa sus rutas al contenedor |
| Tests | Ninguno: `TestcontainersConfiguration` genera un par **nuevo** en cada ejecución con `DynamicPropertyRegistrar` |

> 💡 Spring Boot **no lee el `.env`** por sí solo: eso lo hace Docker Compose.

---

## 5. Encoder y decoder: cada uno con su clave

RS256 es **asimétrico**: una clave firma y la otra verifica.

```
     par completo (privada + pública)          solo la pública
                  │                                   │
                  ▼                                   ▼
             JwtEncoder                          JwtDecoder
      "la máquina de pulseras"          "el de seguridad del escenario"
     se usa 1 vez: en el login             se usa en CADA petición
     lo llama JwtTokenProvider             lo llama Spring (resource server)
```

### `JwtEncoder`: firma al emitir

Nadie lo llama automáticamente: lo usa `JwtTokenProvider.generateToken()` tras validar la contraseña.

```java
JwtClaimsSet claims = JwtClaimsSet.builder()
        .subject(user.getId().toString())
        .claim("email", user.getUsername())
        .claim("roles", List.of(user.getRole().name()))
        .issuedAt(now)
        .expiresAt(now.plus(jwtProperties.expiration()))
        .build();

JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).build();
return jwtEncoder.encode(JwtEncoderParameters.from(header, claims));
```

En `JwtConfig`, el par se mete en un `RSAKey`, que es un **JWK** (*JSON Web Key*): el formato con el que
Nimbus, la librería que firma por debajo, maneja las claves. Con `ImmutableJWKSet` se le da una lista
fija de claves, aquí de una sola.

### `JwtDecoder`: valida al recibir

Lo usa **Spring solo**: `oauth2ResourceServer().jwt()` busca un bean de tipo `JwtDecoder`. Comprueba:

1. **La firma** cuadra con la clave pública.
2. **El algoritmo** es RS256 (lo fijamos con `.signatureAlgorithm(SignatureAlgorithm.RS256)`).
3. **`exp`** no ha pasado (`JwtTimestampValidator`, con **60 s** de tolerancia por desfase de reloj).

### Por qué se fija el algoritmo: *algorithm confusion*

La cabecera `alg` la escribe quien envía el token, así que no es de fiar. Si el servidor la obedeciera:

```
Atacante: conoce la clave PÚBLICA (la conoce cualquiera)
  1. escribe un token con roles ["ADMIN"] y cabecera {"alg":"HS256"}
  2. lo firma con HMAC, usando la clave pública como si fuera un secreto
Servidor ingenuo: "pone HS256 → HMAC con mi clave (la pública)" → cuadra → ¡ADMIN!
```

Con el algoritmo fijado, el decoder rechaza cualquier token que no sea RS256 sin llegar a mirar la firma.
Lo cubre el test `should_return401_when_tokenIsSignedWithHs256UsingPublicKey`.

### Por qué son beans

1. **Spring los busca por tipo.** Igual que el `PasswordEncoder`: al ser beans, el resource server los encuentra sin que se los pases.
2. **Se crean una vez.** Preparar las claves y montar los validadores se hace al arrancar. Son *thread-safe*.
3. **Inyección y tests.** `JwtTokenProvider` recibe el encoder por constructor; en un test unitario se mockea.

**Por qué el par de claves NO es un bean:** `rsaKey()` es un método privado de `JwtConfig` para no
publicar la clave privada como una pieza más que inyectar.

### Por qué están en `JwtConfig` y no en `SecurityConfig`

A Spring le da igual: encuentra los `@Bean` en cualquier `@Configuration`. Es organización:

- `SecurityConfig` → **qué** rutas se protegen y con qué filtros.
- `JwtConfig` + `JwtProperties` → **cómo** se firman y validan los tokens (mismo patrón que `CorsConfig` + `CorsProperties`).

---

## 6. Flujo del login

`POST /api/workout-service/auth/login` con `{"email":"Dani@A.com","password":"12345678"}`

```
Cadena de filtros → /auth/** está en PUBLIC_PATHS → pasa sin token
  ▼
AuthController.login()                @Valid: email y password @NotBlank   ✗ → 400
  ▼
AuthServiceImpl.login()
  │ authenticationManager.authenticate(email, password)
  │   └─ ProviderManager → DaoAuthenticationProvider
  │        ├─ UserDetailsServiceImpl.loadUserByUsername()   normaliza el email y busca en BD
  │        └─ passwordEncoder.matches(password, hash)       BCrypt
  │      ✗ → BadCredentialsException ───────────────────────────────┐
  │      ✓ → Authentication con un SecurityUser como principal      │
  ▼                                                                  │
JwtTokenProvider.generateToken(user)                                 │
  │ claims (sub, email, roles, iat, exp) + cabecera RS256            │
  │ → jwtEncoder.encode()                                            │
  ▼                                                                  ▼
200 {"accessToken":"eyJ…","expiresAt":"…"}          GlobalExceptionHandler → 401 ErrorResponse
                                                    "Email o contraseña incorrectos"
```

### Decisiones del login

| Decisión | Por qué |
|---|---|
| **`AuthenticationManager` como bean** (`SecurityConfig`) | Con Basic lo usaba el filtro por dentro. Ahora lo llamamos nosotros desde el servicio y Spring no lo publica por defecto |
| **No se captura `BadCredentialsException`** en el servicio | La traduce a 401 el `GlobalExceptionHandler`, igual que `ConflictException` → 409. Sin ese handler sería un **500** |
| **Mismo mensaje** si el email no existe o la contraseña es incorrecta | No revela qué emails están registrados. Además `DaoAuthenticationProvider` ejecuta un BCrypt "de mentira" para que tampoco se note por el tiempo de respuesta |
| **`LoginRequest` solo con `@NotBlank`** | No repite las reglas del registro: si el formato no encaja, no hay usuario y es el mismo 401 |
| **200, no 201** | El login no crea ningún recurso |
| **`@Transactional(readOnly = true)`** | Solo lee de la BD |
| **`JwtTokenProvider` separado del servicio** | El servicio orquesta; el provider sabe qué va dentro del token. Es `@Component` (pieza técnica, como `SecurityUser`), no un servicio con interfaz + impl |
| **`expiresAt` en la respuesta** | El front sabe cuándo caduca sin decodificar el token |

> 💡 Este 401 **sí** pasa por el `GlobalExceptionHandler` porque se lanza dentro de un controller.
> Los 401 de rutas protegidas no (ver [`spring-security.md` § 4](spring-security.md#4-errores-de-seguridad-401-y-403)).

---

## 7. Flujo de una petición con token

`GET /api/workout-service/programs` con `Authorization: Bearer eyJ…`

```
CorsFilter
  ▼
BearerTokenAuthenticationFilter                  ← sustituye a BasicAuthenticationFilter
  │ 1. Extrae el texto tras "Bearer "             sin cabecera → sigue sin autenticar (ver § 11)
  │                                               cabecera mal formada → entry point → 401
  ▼
JwtAuthenticationProvider
  │ 2. jwtDecoder.decode(token)                   ◄── NUESTRO BEAN (JwtConfig)
  │      ├─ ¿firma correcta?    ✗ ┐
  │      ├─ ¿RS256?             ✗ ├─→ InvalidBearerTokenException → entry point → 401
  │      └─ ¿exp en el futuro?  ✗ ┘
  │ 3. jwtAuthenticationConverter.convert(jwt)    ◄── NUESTRO BEAN (JwtConfig)
  │      roles ["USER"] → ROLE_USER,  name = sub ("1")
  ▼
SecurityContextHolder = JwtAuthenticationToken (usuario autenticado)
  ▼
AuthorizationFilter                               ¿authenticated()? ✓
  ▼
ProgramController
```

**En ningún punto se consulta la BD.** Todo lo necesario va dentro del token y la firma garantiza
que no se ha tocado: es la **validación sin estado**. La contrapartida: no se puede "revocar" un
token concreto antes de que caduque (sección 12). Por eso la vida es corta.

| | HTTP Basic (antes) | JWT (ahora) |
|---|---|---|
| Filtro | `BasicAuthenticationFilter` | `BearerTokenAuthenticationFilter` |
| Provider | `DaoAuthenticationProvider` | `JwtAuthenticationProvider` |
| Qué comprueba | `UserDetailsService` (BD) + BCrypt | `JwtDecoder` (firma + `exp`) |
| BD por petición | Sí | **No** |
| Contraseña viaja | En cada petición | Solo en el login |

`UserDetailsService` y `PasswordEncoder` **no desaparecen**: ahora solo trabajan en el login.

---

## 8. Roles: del claim a las authorities

Por defecto Spring lee el claim **`scope`** (lo estándar en OAuth2) y crea authorities `SCOPE_xxx`.
Nosotros guardamos `roles` y `hasRole("ADMIN")` busca `ROLE_ADMIN`. El `JwtAuthenticationConverter`
de `JwtConfig` lo adapta:

```java
JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
authorities.setAuthoritiesClaimName("roles");   // lee "roles" en vez de "scope"
authorities.setAuthorityPrefix("ROLE_");        // "USER" → "ROLE_USER"
```

```
token:  { "sub": "1", "roles": ["USER"] }
            │              │
            │              └──► ROLE_USER       (nuestro converter)
            │                   FACTOR_BEARER   (lo añade Spring Security 7 solo)
            └─────────────────► authentication.getName() = "1"
```

- **`getName()` = `sub`** = el id del usuario. Es lo que lee `CurrentUser` para filtrar los datos por dueño (ver abajo).
- **`FACTOR_BEARER`**: Spring Security 7 añade una authority que dice **con qué mecanismo** se autenticó
  (un login con contraseña llevaría `FACTOR_PASSWORD`). Es la base de su soporte **multifactor (MFA)**,
  donde se puede exigir p. ej. contraseña + código. No lo usamos, pero aparece en los tests.
- El `principal` ya **no es un `SecurityUser`**: es el propio `Jwt`. Para leer un claim en un controller:
  `@AuthenticationPrincipal Jwt jwt` → `jwt.getClaimAsString("email")`.

### Leer el usuario actual en los servicios: `CurrentUser`

Para filtrar los datos por dueño, los servicios necesitan el id del usuario de **esta** petición.
Había dos opciones:

| | `@AuthenticationPrincipal Jwt jwt` en el controller | `CurrentUser` inyectado en el servicio ✅ |
|---|---|---|
| Dónde se lee | Controller, y se pasa `userId` al servicio | Dentro del servicio, con `currentUser.idUser()` |
| Firmas del servicio | Todas ganan un parámetro `userId` | No cambian |
| Tests unitarios | Hay que pasar el id en cada llamada | `when(currentUser.idUser()).thenReturn(1L)` |
| Acoplamiento | El controller conoce el tipo `Jwt` | Solo `CurrentUser` conoce Spring Security |

**Por qué un singleton no puede guardar el usuario en un campo.** `CurrentUser` es un `@Component`:
una sola instancia para toda la app. Si tuviera `private Long idUser`, las peticiones de A y B que
llegan a la vez escribirían y leerían el **mismo** campo → A podría ver los datos de B (justo el fallo
BOLA que queremos evitar). Regla: **los beans singleton no guardan estado de la petición.**

**Cómo lo hace entonces: `ThreadLocal`.** `SecurityContextHolder` guarda la `Authentication` en un
`ThreadLocal`, un "casillero por hilo". Tomcat atiende cada petición en su propio hilo, así que
aunque `CurrentUser` sea compartido, cada llamada a `idUser()` abre el casillero del hilo que la hace:

```
Hilo petición A ──► BearerTokenAuthenticationFilter ──► ThreadLocal[A] = token de A (sub "1")
Hilo petición B ──► BearerTokenAuthenticationFilter ──► ThreadLocal[B] = token de B (sub "2")

ProgramServiceImpl (singleton) ──► currentUser.idUser()
                                     ├─ ejecutado por el hilo A → lee ThreadLocal[A] → 1
                                     └─ ejecutado por el hilo B → lee ThreadLocal[B] → 2
```

🎪 En el festival: `CurrentUser` es el guardia de la puerta. No apunta en una libreta quién ha
entrado (eso se mezclaría); **mira la pulsera de la persona que tiene delante** en cada momento.
Al acabar la petición, Spring vacía el casillero para que el hilo, que vuelve al pool, no arrastre
el usuario anterior.

**Detalles de la implementación:**
- Usa `authentication.getName()` (el `sub`) y no el objeto `Jwt`: no se acopla al tipo de token y
  funciona igual con `jwt()` en los tests de integración (`jwt().jwt(j -> j.subject("1"))`).
- Descarta `AnonymousAuthenticationToken`: en endpoints `permitAll` Spring mete un usuario
  `"anonymousUser"` que cuenta como autenticado, y `Long.valueOf("anonymousUser")` fallaría con un
  error confuso.
- Sin usuario lanza `IllegalStateException`: llamar a `idUser()` desde un endpoint sin proteger es un
  error de programación, no del cliente.

---

## 9. Swagger y pruebas a mano

### Desde Swagger UI (`http://localhost:8080/swagger-ui.html`)

1. `POST /auth/login` → copia el `accessToken`.
2. Botón **Authorize** → pega **solo el token** (sin `Bearer `: Swagger lo añade).
3. Llama a cualquier endpoint → 200.
4. *Logout* en Authorize → 401 con `ErrorResponse`.

Lo configura `OpenApiConfig` con un `SecurityScheme` HTTP `bearer` (`bearerFormat("JWT")`, solo informativo).
Login y registro llevan `@SecurityRequirements` vacío → sin candado.

### Con curl

```bash
# Login → 200 con accessToken
curl -s -X POST http://localhost:8080/api/workout-service/auth/login \
  -H "Content-Type: application/json" \
  -d '{"email":"dani@a.com","password":"12345678"}'

# Con token → 200
curl -i http://localhost:8080/api/workout-service/programs -H "Authorization: Bearer <accessToken>"

# Sin token → 401 "Se requiere autenticación"
curl -i http://localhost:8080/api/workout-service/programs
```

### Experimentos que merece la pena hacer

| Experimento | Resultado esperado |
|---|---|
| Pega el token en [jwt.io](https://jwt.io) | Ves `sub`, `email`, `roles`, `iat`, `exp` **sin tener ninguna clave**. La cabecera dice `RS256` y, si pegas `keys/jwt-public.pem`, verifica la firma |
| Cambia una letra del payload y repite la petición | 401 "El token no es válido o ha caducado" |
| Pon `app.jwt.expiration=1m`, espera 2 minutos y repite | 401 (recuerda los 60 s de tolerancia) |
| Genera **otro par** de claves, reinicia y usa el token viejo | 401: la firma ya no cuadra |
| `curl -u dani@a.com:12345678 …` (HTTP Basic) | 401: Basic ya no se acepta |

---

## 10. Tests

| Test | Qué demuestra |
|---|---|
| Login correcto | El token se valida con el **mismo `JwtDecoder`** de la API: `sub`, `email`, `roles`, `alg=RS256`, `exp - iat = 1h` |
| Login con contraseña mala / email inexistente | Mismo 401 y mismo mensaje |
| `.with(jwt())` → 200 | Usuario autenticado "como si" trajera un JWT válido, sin firmar nada (equivalente JWT de `@WithMockUser`) |
| Registro → login → `Bearer` → 200 | Flujo real de punta a punta |
| Payload manipulado → 401 | La firma no cuadra (sección 3) |
| Token caducado → 401 | Firmado con la clave buena vía `JwtEncoder`, pero con `exp` hace una hora |
| Firmado con otra clave privada → 401 | Generarse un par RSA propio no sirve de nada |
| HS256 firmado con la clave pública → 401 | El algoritmo está fijado: no hay *algorithm confusion* (sección 5) |
| HTTP Basic → 401 | La contraseña solo viaja en el login |
| Converter | `ROLE_USER` + `FACTOR_BEARER` y `getName()` = id |
| `/v3/api-docs` | Esquema bearer en Swagger y login/registro sin candado |

```java
// jwt() de spring-security-test: no pasa por el JwtDecoder. Se puede personalizar:
mockMvc.perform(get(url).with(jwt().jwt(j -> j.subject("1"))
                               .authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))));
```

---

## 11. Recorrido depurando

Contrastado con el código fuente de **Spring Security 7.1.3**. En IntelliJ: `Ctrl+N` → clase →
breakpoint → arranca en Debug → lanza la petición. Para ver los filtros activos:
`logging.level.org.springframework.security=TRACE` (muy ruidoso, quítalo después).

### Breakpoint 1 — `BearerTokenAuthenticationFilter.doFilterInternal`

```java
authenticationRequest = this.authenticationConverter.convert(request);          // (a)
// catch (OAuth2AuthenticationException) → authenticationEntryPoint.commence → return   (b)
if (authenticationRequest == null) { filterChain.doFilter(request, response); return; }  // (c)
try {
    Authentication result = authenticationManager.authenticate(authenticationRequest);  // (d)
    context.setAuthentication(result);                                          // (e)
    filterChain.doFilter(request, response);
} catch (AuthenticationException failed) {
    this.authenticationFailureHandler.onAuthenticationFailure(...);             // (f)
}
```

- **(a)** `DefaultBearerTokenResolver` busca `Authorization: Bearer …`. Devuelve un
  `BearerTokenAuthenticationToken` **no autenticado** que solo contiene el texto del token.
- **(b)** Cabecera `Bearer` mal formada → *"Bearer token is malformed"* → 401 directo.
- **(c) Sin token** (o con `Authorization: Basic`): el filtro **no rechaza nada**, deja pasar. El 401 lo
  produce más adelante `AuthorizationFilter` + `ExceptionTranslationFilter` (ver [`spring-security.md` § 4](spring-security.md#4-errores-de-seguridad-401-y-403)).
- **(d)** Delega en el `AuthenticationManager` → breakpoint 2.
- **(e)** Éxito: el usuario queda en el `SecurityContextHolder` para el resto de la petición.
- **(f)** Fallo: el `AuthenticationEntryPointFailureHandler` llama a **nuestro** `JsonAuthenticationEntryPoint` → 401.
  Hace `return`: la petición **nunca llega** al controller.

### Breakpoint 2 — `JwtAuthenticationProvider.authenticate`

```java
Jwt jwt = getJwt(bearer);                                   // → jwtDecoder.decode(token)
AbstractAuthenticationToken token = this.jwtAuthenticationConverter.convert(jwt);
```

`getJwt` traduce los errores del decoder: un `BadJwtException` (firma mala, caducado, mal formado)
se convierte en `InvalidBearerTokenException` → por eso el header de respuesta lleva `error="invalid_token"`.

### Breakpoint 3 — `NimbusJwtDecoder.decode`

```java
JWT jwt = parse(token);                 // Base64URL → header + claims. Si no es un JWT → error
Jwt createdJwt = createJwt(token, jwt); // jwtProcessor.process(...) → VERIFICA LA FIRMA con la clave pública
return validateJwt(createdJwt);         // JwtValidators.createDefault(): JwtTimestampValidator (exp/nbf, 60 s de margen)…
```

- Firma incorrecta → falla en `createJwt` (*"Signed JWT rejected: Invalid signature"*).
- Caducado → falla en `validateJwt` (*"Jwt expired at …"*).
- Ese detalle va en la cabecera `WWW-Authenticate` (`error_description`); en el cuerpo damos un mensaje genérico.

### Breakpoint 4 — `JwtAuthenticationConverter.convert`

```java
authorities = jwtGrantedAuthoritiesConverter.convert(jwt);  // "roles" → ROLE_USER (nuestra config)
authorities.add(FactorGrantedAuthority.fromAuthority(BEARER_AUTHORITY));   // FACTOR_BEARER
return new JwtAuthenticationToken(jwt, principal, authorities);
```

### Breakpoint 5 — `ProgramController.findAll`

Evalúa (`Alt+F8`) `SecurityContextHolder.getContext().getAuthentication()`:

```
JwtAuthenticationToken
├── principal     = Jwt                       ← el token decodificado (headers + claims)
├── name          = "1"                       ← claim sub
├── authorities   = [ROLE_USER, FACTOR_BEARER]
├── credentials   = Jwt
└── authenticated = true
```

Con `STATELESS`, al acabar la petición el contexto se vacía: la siguiente empieza otra vez en el breakpoint 1.

### Quién produce cada 401

| Caso | Dónde se decide | Quién escribe el 401 |
|---|---|---|
| Sin token | `AuthorizationFilter` (usuario anónimo) | `ExceptionTranslationFilter` → `JsonAuthenticationEntryPoint` |
| `Bearer` mal formado | `DefaultBearerTokenResolver` | `BearerTokenAuthenticationFilter` → `JsonAuthenticationEntryPoint` |
| Firma incorrecta / manipulado | `NimbusJwtDecoder.createJwt` | `BearerTokenAuthenticationFilter` → `JsonAuthenticationEntryPoint` |
| Caducado | `NimbusJwtDecoder.validateJwt` | `BearerTokenAuthenticationFilter` → `JsonAuthenticationEntryPoint` |
| Login con credenciales malas | `DaoAuthenticationProvider` | `GlobalExceptionHandler` (va por controller) |

---

## 12. Limitaciones y siguientes pasos

### No se puede revocar un token

El decoder no consulta la BD, así que no hay forma de "invalidar" **un** token concreto: un logout
en el front solo borra el token de su memoria; quien tenga una copia puede usarla hasta `exp`.
Opciones si hiciera falta: vida más corta, una lista negra en BD/Redis (pierde la ventaja de no
consultar nada) o cambiar el par de claves (invalida **todos**).

### Refresh tokens (fuera de alcance, a propósito)

**Qué problema resuelven:** con tokens de 1 h, el usuario tendría que hacer login cada hora. Subir la
vida a días haría que un token robado valiera días. El refresh token separa las dos cosas:

```
Login ──► access token  (15 min – 1 h, va en cada petición)
          refresh token (días/semanas, SOLO va a POST /auth/refresh, guardado en BD)

Cuando el access caduca:
  POST /auth/refresh {refreshToken} ──► nuevo access token (y normalmente un refresh nuevo: "rotación")
```

- El access token sigue siendo corto → si lo roban, dura poco.
- El refresh token **sí** está en BD → se puede **revocar** (logout real, "cerrar sesión en todos los dispositivos").

**Por qué no todavía:** exige una tabla nueva, un endpoint más, rotación y detección de reutilización,
y decidir dónde lo guarda el front (normalmente una cookie `HttpOnly`, lo que obliga a **reactivar CSRF**
para ese endpoint). Para una app de aprendizaje, 1 h y volver a hacer login es suficiente.

### HS256 vs RS256

Hasta diciembre de 2026 los tokens se firmaban con HS256. El cambio está decidido en el ADR-0005.

| | HS256 (antes) | RS256 (ahora) |
|---|---|---|
| Claves | **Un secreto** que firma y valida | **Par**: privada firma, pública valida |
| Quién puede emitir | Cualquiera que pueda validar | Solo quien tiene la privada |
| Cuándo compensa | Un solo servicio emite y valida | Otros servicios (`progress-service`, el gateway) deben validar **sin poder emitir** |

**Siguiente paso posible: JWKS.** Un endpoint que publica las claves públicas, para que los demás
servicios las descarguen solos. Permite rotar claves sin reconfigurar nada, pero hace que todos dependan
de ese endpoint; por eso el ADR lo descarta de momento.

### Dónde guarda el token Angular

| Opción | XSS (JS malicioso en tu web) | CSRF |
|---|---|---|
| Memoria (variable) | Más difícil de robar, pero se pierde al recargar | No aplica |
| `localStorage` ✅ | Lo puede leer cualquier script | No aplica |
| Cookie `HttpOnly` | El JS no puede leerla | **Sí aplica** → reactivar CSRF |

**Elegida: `localStorage`** (`AuthService` de `fitness-web`), para que la sesión sobreviva a recargar la página.
El razonamiento está en `fitness-web/notes/auth-token-storage.md`.

---

## Referencias

- Spring Security → *OAuth2 → Resource Server → JWT* (sobre todo *Configuring Authorization* y *Extracting Authorities Manually*)
- RFC 7519 (JWT): sección 4.1, *Registered Claim Names* (`sub`, `exp`, `iat`…)
- RFC 6750 (Bearer Token Usage): cabecera `WWW-Authenticate: Bearer` y `error="invalid_token"`
- [jwt.io](https://jwt.io) para decodificar tokens
