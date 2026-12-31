# OWASP API Security Top 10 (2023) aplicado a fitness-api

Para cada riesgo: qué es, **cómo sería el fallo aquí** y **dónde está la defensa** (o que falta).
Estado: ✅ cubierto · ⚠️ parcial / hueco conocido · ➖ no aplica todavía.
Los ids del checklist (`S1`…`S10`) se refieren a `../SKILL.md`.

Fuente: owasp.org — "OWASP API Security Top 10 – 2023".

---

## API1 · Broken Object Level Authorization (BOLA) — ✅ · S2, S3, S10

**Qué es:** la API recibe un id de objeto del cliente y lo devuelve o modifica sin comprobar que pertenece a quien
llama. Es el fallo n.º 1 en APIs porque cualquier endpoint con un `{id}` es candidato.

**Aquí sería:** el usuario B, con su propio token, llama a `GET /workout-sessions/5` y recibe la sesión del usuario A;
o hace `POST /workout-sessions` con el `routineId` de una rutina de A y registra una sesión en ella.

**Defensa:**
- El dueño solo está en la raíz (`programs.user_id`, `workout_sessions.user_id`, `measures.user_id`); los hijos lo heredan.
- Los repositorios filtran en la consulta: `findByIdAndUserId`, `findByIdAndProgramUserId` (JOIN con programs).
- Lo ajeno → 404 con el mismo mensaje que lo inexistente; el dueño se comprueba antes que los validadores (sin fuga por 409).
- `OwnershipIntegrationTest` con los usuarios A y B.

## API2 · Broken Authentication — ✅ (⚠️ sin revocación) · S1

**Qué es:** login débil, tokens que se pueden falsificar, que no se validan o que no caducan nunca.

**Aquí sería:** un JWT firmado con un secreto hardcodeado (cualquiera con el repo puede fabricar un token de ADMIN);
un decoder que acepta `alg: none` u otro algoritmo; tokens válidos durante meses; fuerza bruta contra `/auth/login`.

**Defensa:**
- Contraseñas con `DelegatingPasswordEncoder` (BCrypt), de 8 a 72 caracteres.
- JWT RS256 fijado en `JwtConfig`, claves PEM desde rutas en variables de entorno con comprobación de ≥ 2048 bits al arrancar, caducidad de 1 h.
- `oauth2ResourceServer().jwt()` valida firma y `exp` en cada petición; sesión STATELESS.
- Límite de 10 intentos por IP y minuto en `/auth/**` (`AuthRateLimitFilter`, Bucket4j).
- ⚠️ Sin revocación de tokens (refresh tokens pendientes).

## API3 · Broken Object Property Level Authorization — ✅ · S4, S6

**Qué es:** el objeto es tuyo, pero puedes leer o escribir **propiedades** que no deberías
(une los antiguos "excessive data exposure" y "mass assignment").

**Aquí sería:**
- Lectura: `UserResponse` devolviendo `passwordHash`; un `ProgramResponse` que incluye el usuario dueño entero.
- Escritura: `POST /auth/register` con `"role": "ADMIN"`; `PUT /programs/7` con `"userId": 2` para pasarle
  un programa a otra persona.

**Defensa:** records de request/response separados de las entidades; `RegisterRequest` no tiene `role` y el servicio
fuerza `Role.USER`; el dueño sale del JWT; los mappers ignoran (`ignore`) los campos del servidor; `UserResponse` no lleva el hash.

## API4 · Unrestricted Resource Consumption — ⚠️ · S9

**Qué es:** no hay límites a cuánto puede pedir un cliente: peticiones por segundo, tamaño de página, tamaño del payload,
coste de cada petición.

**Aquí sería:** un usuario con 5 años de sesiones llama a un endpoint de "listar todas las sesiones" y el servicio carga
miles de sesiones con todos sus ejercicios y series; un body con 10 000 ejercicios; un script machacando `/auth/login`.

**Defensa:**
- ✅ Catálogo paginado (`Pageable` + `@PageableDefault` + `PageResponse`); sesiones acotadas por rango de fechas.
- ✅ `@Size(max)` en los strings; `default_batch_fetch_size=16` reduce el N+1.
- ⚠️ `GET /programs` y `GET /routines` devuelven listas sin paginar (aceptable: son pocas por usuario).
- ⚠️ Sin `@Size(max)` en las listas `exercises`/`sets`, sin máximo en el rango de fechas, sin rate limiting fuera de `/auth/**`.

## API5 · Broken Function Level Authorization — ✅ · S5

**Qué es:** un usuario normal puede llamar a una función pensada para otro rol (admin), a menudo solo adivinando la URL o el método.

**Aquí sería:** un USER llama a `DELETE /exercise-templates/3` y borra un ejercicio del catálogo compartido para todos.

**Defensa:** `@PreAuthorize("hasRole('ADMIN')")` en la escritura del catálogo, `@EnableMethodSecurity`, roles desde el
claim `roles` del JWT con prefijo `ROLE_`, 403 vía `GlobalExceptionHandler.handleAccessDenied` /
`JsonAccessDeniedHandler`, `CatalogAuthorizationIntegrationTest`.

## API6 · Unrestricted Access to Sensitive Business Flows — ✅ · S9

**Qué es:** un flujo legítimo del que se abusa a escala con automatización (no es un fallo en una petición, sino en usarla
muchas veces): registros masivos, reventa, spam.

**Aquí sería:** un bot que llama a `POST /auth/register` miles de veces para llenar la tabla `users`
o para averiguar qué emails están registrados (409 "Ya existe un usuario…").

**Defensa:** código de invitación en el registro (`InviteCodeValidator`, 403), comprobado **antes** que el email para que
el 409 solo lo vea quien tiene el código, y límite por IP en `/auth/**` (`AuthRateLimitFilter`, 429).

## API7 · Server Side Request Forgery (SSRF) — ➖

**Qué es:** la API descarga una URL que le da el cliente, así que un atacante consigue que el servidor llame a servicios
internos (`http://localhost:8080/actuator`, los metadatos del cloud en `169.254.169.254`).

**Aquí sería:** si algún día el servicio **descargara** el `imageUrl`/`videoUrl` de `ExerciseTemplate`
(para hacer una miniatura, comprobar que existe…), un ADMIN podría apuntarlo a `http://mysql:3306`.

**Defensa:** ➖ hoy las URLs solo se guardan y se devuelven; las carga el navegador. Si eso cambia:
lista de hosts/esquemas permitidos (solo `https`), sin seguir redirecciones, bloquear rangos de IP privados.
También será relevante más adelante con el gateway y las llamadas entre servicios.

## API8 · Security Misconfiguration — ✅ (⚠️ ajustes de dev) · S1, S7, S8

**Qué es:** valores por defecto inseguros, errores demasiado detallados, CORS abierto, funcionalidades innecesarias activadas,
cabeceras que faltan.

**Aquí sería:** stack traces con SQL en una respuesta 500; `allowedOrigins("*")`; todos los endpoints de actuator
públicos (`/actuator/env` enseña las variables de entorno, incluidas las contraseñas de la BD); `show-sql` en los logs de producción.

**Defensa:** handler catch-all con mensaje genérico; orígenes CORS por perfil (`CorsProperties`);
solo `/actuator/health` es público; `show-sql` y las estadísticas de Hibernate solo en `application-dev.properties`;
CSRF desactivado **con razonamiento** (stateless + cabecera Bearer); secretos por variable de entorno.

## API9 · Improper Inventory Management — ✅

**Qué es:** no saber qué APIs, versiones o entornos existen: versiones antiguas o endpoints de depuración que siguen
desplegados y sin proteger.

**Aquí sería:** un `/api/v1/...` que sigue funcionando junto a `/v2` sin las nuevas comprobaciones de dueño; Swagger UI
público en producción enseñando todos los endpoints; un endpoint de prueba olvidado.

**Defensa:** ruta base única en `ApiConfig.API_BASE_URL`; todos los controllers documentados en OpenAPI (inventario);
la colección de Postman refleja los endpoints; Swagger está apagado en `prod` (`springdoc.api-docs.enabled=false` y
`springdoc.swagger-ui.enabled=false` en `application-prod.properties`).

## API10 · Unsafe Consumption of APIs — ➖

**Qué es:** fiarse más de los datos de APIs de terceros u otras APIs internas que de la entrada del usuario
(sin validar, sin timeouts, siguiendo redirecciones).

**Aquí sería:** cuando `progress-service` consuma eventos de entrenamientos desde RabbitMQ, se fía de un `userId` del
mensaje sin validarlo, o un evento mal formado tumba el consumidor una y otra vez (poison pill).

**Defensa:** ➖ pendiente (RabbitMQ, gateway). Cuando llegue: validar los mensajes como si fueran requests (esquema, Bean Validation),
Dead Letter Queue para los eventos inválidos y reintentos limitados (ADR-0004). No hay llamadas HTTP entre servicios (ADR-0001).
