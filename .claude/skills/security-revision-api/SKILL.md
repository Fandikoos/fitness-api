---
name: security-revision-api
description: Úsala al REVISAR un cambio o un pull request de fitness-api que toque controllers, servicios, repositorios, DTOs, mappers, entidades o la configuración de seguridad (SecurityConfig, JwtConfig, CurrentUser, GlobalExceptionHandler). Checklist de seguridad basado en el OWASP API Security Top 10 (BOLA, autenticación, autorización a nivel de propiedad y de función, consumo de recursos, fugas en errores, secretos). Dice qué comprobar, no cómo construir: para crear un endpoint usa new-endpoint.
---

# Revisión de seguridad — checklist de fitness-api

Es un checklist de **revisión**: dice qué buscar en un diff, no cómo escribir el código
(para eso está `new-endpoint`). Cada punto tiene un id (`S1`…`S10`) para que un hallazgo pueda citarlo,
el riesgo OWASP del que protege, el patrón correcto **de este proyecto** y las señales de alarma.

Contexto de cada riesgo, con un ejemplo en fitness-api: `references/owasp-api-top10.md`.
Explicaciones largas: `docs/spring-security.md`, `docs/jwt.md`.

## Cómo aplicarlo

1. Lista los ficheros cambiados. Si ninguno es un controller, servicio, repositorio, DTO, mapper, entidad,
   validador, clase de `config/` o `security/`, o un `application*.properties`, este checklist no aplica.
2. Para **cada endpoint nuevo o modificado**, recorre la petición de punta a punta:
   `SecurityConfig` → método del controller → servicio → consulta del repositorio → mapper → DTO de respuesta.
   No juzgues un controller aislado: el filtro de dueño vive en la consulta del repositorio.
3. Repasa S1–S10. Sáltate los puntos que no apliquen al cambio, pero dilo.
4. Reporta cada hallazgo con: id del checklist + id OWASP, fichero:línea, el ataque concreto
   ("el usuario B llama a `GET /workout-sessions/5` con su propio token y recibe la sesión del usuario A")
   y el arreglo siguiendo el patrón del proyecto. **Escribe los hallazgos en español.**
5. Gravedad: los fallos de S1, S2, S3 y S5 son **bloqueantes** (datos de otros usuarios o funciones de admin
   accesibles). El resto son importantes, salvo que el impacto sea claramente menor.

---

## S1 · Autenticación: protegido por defecto — API2

- Todo endpoint exige token salvo que su ruta esté en `PUBLIC_PATHS` (`config/SecurityConfig`).
  La cadena termina en `.anyRequest().authenticated()`, así que un endpoint nuevo queda protegido **sin hacer nada**.
- ✅ Correcto: `ApiConfig.API_BASE_URL + "auth/**"` es público a propósito (sin login nadie podría conseguir un token).
- 🚩 Señales de alarma:
  - Una entrada nueva en `PUBLIC_PATHS` o un `permitAll()` nuevo sin un comentario que explique por qué debe ser público.
  - Un comodín demasiado amplio (`"/api/**"`, `"/actuator/**"` en vez de `/actuator/health`).
  - Cambios en `JwtConfig` / `JwtTokenProvider` que relajen la validación: algoritmo distinto de `SignatureAlgorithm.RS256`
    fijado, claves que no salen de `${JWT_PRIVATE_KEY_PATH}` / `${JWT_PUBLIC_KEY_PATH}`, quitar la comprobación de 2048 bits, caducidad mayor de `1h`.
  - Cambiar `csrf`, o pasar el JWT a una cookie (entonces hay que reactivar CSRF — `docs/spring-security.md § 1`).
  - Un servicio que llama a `currentUser.idUser()` desde un endpoint público (lanza `IllegalStateException` → 500).

## S2 · Dueño filtrado EN LA CONSULTA, lo ajeno = 404 — API1 (BOLA)

- Los datos con dueño (`programs`, `workout_sessions` y todo lo que cuelga de ellos, y `measures`) se leen con un método
  de repositorio que filtra por el usuario actual:
  `findByIdAndUserId`, `existsByIdAndUserId`, `findAllByUserId`, `findByIdAndProgramUserId`…
  El id de usuario sale de `currentUser.idUser()`.
- ✅ Correcto (`WorkoutSessionServiceImpl.getById`):
  ```java
  workoutSessionRepository.findByIdAndUserId(id, currentUser.idUser())
          .orElseThrow(() -> new EntityNotFoundException("No se encontro la sesión de entrenamiento con id: " + id));
  ```
- Un recurso ajeno responde **404 con el mismo mensaje** que uno inexistente, nunca 403
  (un 403 confirma que el id existe).
- Los listados también filtran: `findAllByUserId(userId)`, nunca `findAll()`.
- 🚩 Señales de alarma:
  - `findById(id)` / `findAll()` / `existsById` / `deleteById` **antes** de cualquier comprobación de dueño sobre datos con dueño.
  - `findById` + `if (!entity.getUser().getId().equals(userId))` en Java: funciona, pero rompe la regla del proyecto
    (filtrar en la consulta) y suele acabar filtrando 403 vs 404.
  - Una `@Query` o derived query nueva sobre una entidad con dueño sin condición de `user`.
  - Lanzar `AccessDeniedException` / devolver 403 por datos de otro usuario.
  - Excepción: un método de repositorio sin filtro de usuario es válido **solo** si el servicio ya comprobó que el
    padre es del usuario (ej. `RoutineRepository.findByProgramId` después de `existsByIdAndUserId(programId, …)`).
    Comprueba que el comentario lo dice y que la comprobación ocurre de verdad antes.
  - El catálogo (`ExerciseTemplate`) es compartido y no tiene dueño: ahí `findById` es correcto.

## S3 · Los ids ajenos que llegan en el request también se comprueban — API1 (BOLA)

- Cualquier id que llegue en el body o en la ruta apuntando a un recurso con dueño (`routineId` en una sesión,
  `programId` en una rutina) se carga con el filtro de dueño, no basta con que "exista".
- ✅ Correcto (`WorkoutSessionServiceImpl.createWorkoutSession`, `RoutineServiceImpl.findOwnedProgram`):
  ```java
  RoutineEntity routine = routineRepository.findByIdAndProgramUserId(request.routineId(), userId)
          .orElseThrow(() -> new EntityNotFoundException("No se encontró la rutina con id: " + request.routineId()));
  ```
- **El orden importa**: dueño (404) **antes** que los validadores de negocio (409/422). Si no, un 409
  "ya existe una sesión ese día" sobre una rutina ajena confirma que existe y que su dueño entrenó ese día.
- También en las **actualizaciones que mueven** un recurso: `PUT /routines/{id}` con el `programId` de otro usuario
  debe dar 404 (lo cubre `should_return404_when_userBMovesOwnRoutineToProgramOfUserA`).
- 🚩 Señales de alarma: `programRepository.findById(request.programId())`, `getReferenceById(request.xxxId())` sobre
  una entidad con dueño, un validador que se ejecuta antes de la búsqueda con dueño.

## S4 · Entrada: Bean Validation y sin mass assignment — API3 (escritura)

- Los records de request tienen Bean Validation (`@NotNull`, `@NotBlank`, `@Size(max = …)` igual a la columna,
  `@PastOrPresent`…), las listas anidadas llevan `@Valid` y el controller usa `@Valid @RequestBody`.
- El request **nunca** trae campos que decide el servidor: `userId`, `role`, `id`, `createdAt`,
  `passwordHash`, `active` (cuando tiene su propio endpoint)…
- El dueño sale del JWT: `entity.setUser(userRepository.getReferenceById(currentUser.idUser()))`.
- En los mappers, los campos que decide el servidor van con `@Mapping(target = "...", ignore = true)` en `toEntity`.
- ✅ Correcto (`AuthServiceImpl.register`): `RegisterRequest` solo tiene email, password, displayName e inviteCode;
  el servicio pone `user.setRole(Role.USER)`, así que nadie puede registrarse como ADMIN.
- 🚩 Señales de alarma: `Role role` o `Long userId` en un record de request; un mapper que copia `user`/`role`;
  falta `@Valid`; strings sin `@Size(max)` (→ 500 de la BD en vez de 400, y payloads sin límite);
  una entidad usada como `@RequestBody`.

## S5 · Nivel de función: operaciones de admin — API5

- Las reglas de rol van en el método del controller: `@PreAuthorize("hasRole('ADMIN')")` + `@ApiResponse(responseCode = "403")`.
  `SecurityConfig` solo decide público vs autenticado.
- ✅ Correcto: create / update / delete de `ExerciseTemplateController`.
- Datos compartidos (catálogo) → la escritura es de ADMIN. Datos con dueño → sin rol, el control es el filtro de dueño (S2).
- 🚩 Señales de alarma:
  - Un endpoint de escritura nuevo sobre datos compartidos (catálogo, o cualquier tabla global futura) sin `@PreAuthorize`.
  - `@PreAuthorize` en la clase cuando los GET deben seguir abiertos a USER.
  - Roles comprobados en Java (`if (user.getRole() == ADMIN)`) o con `requestMatchers(...).hasRole(...)`.
  - Quitar `@EnableMethodSecurity` (todos los `@PreAuthorize` dejan de funcionar sin avisar).
  - Un endpoint que permite a un usuario cambiar roles o tocar otros usuarios sin ser ADMIN.

## S6 · Salida: solo lo que necesita el cliente — API3 (lectura)

- Las respuestas son records, nunca entidades. Revisa campo a campo qué expone el record de respuesta.
- ✅ Correcto: `UserResponse` no tiene `passwordHash`. `LoginResponse` solo devuelve token + caducidad.
- 🚩 Señales de alarma: una entidad dentro de un `ResponseEntity<…>` o de una `List<…>` que devuelve un controller;
  `passwordHash`, emails o ids de otros usuarios, o un `UserResponse` anidado dentro de la respuesta de un programa/sesión;
  un `toResponse` que mapea una entidad relacionada entera "porque es más fácil".

## S7 · Los errores y los logs no filtran detalles — API8

- Sin `try/catch` en los controllers: `GlobalExceptionHandler` convierte las excepciones en `ErrorResponse`.
  El catch-all `handleUnexpectedException` loguea el stack trace y devuelve un mensaje genérico.
- Los errores de login usan un mensaje fijo ("Email o contraseña incorrectos"): no revela si el email existe.
- Los logs usan ids, no emails ni tokens (`log.info("Usuario registrado con id {}", saved.getId())`).
- 🚩 Señales de alarma: meter en la respuesta el `ex.getMessage()` de una excepción desconocida o de SQL; `e.printStackTrace()`;
  mensajes que distinguen "no existe" de "no es tuyo"; loguear el body de un request, una contraseña, un JWT o un email;
  activar `server.error.include-stacktrace`/`include-message`; logs SQL (`show-sql`) activos fuera de `dev`.
- Riesgo conocido y aceptado: `register` responde 409 "Ya existe un usuario registrado con el email…", lo que permite
  enumerar emails. Señálalo solo si el cambio lo empeora.

## S8 · Secretos y configuración — API8

- Secretos solo por variable de entorno: `${DB_PASSWORD}`, `${SPRING_DATASOURCE_PASSWORD}`. Las claves RSA de los JWT, como ficheros
  `.pem` fuera del repositorio; en la configuración solo va su ruta.
- Los orígenes CORS salen de `app.cors.allowed-origins` (`CorsProperties`); en prod, de `${CORS_ORIGIN}`.
- 🚩 Señales de alarma: un secreto, contraseña o token literal en `.java`, `.properties`, `compose.yaml`, tests o en la
  colección de Postman; un valor por defecto para un secreto (`${DB_PASSWORD:changeme}`); `allowedOrigins("*")` junto con
  credenciales; exponer endpoints nuevos de actuator (`management.endpoints.web.exposure.include=*`).

## S9 · Consumo de recursos — API4

- Las colecciones que crecen sin límite por usuario (sesiones, series registradas) deberían paginarse
  (`Pageable` + `PageResponse`, como `ExerciseTemplateController` con `@PageableDefault`) o acotarse por un rango.
- Los bodies con listas llevan `@Size(max = …)` en la lista cuando hay un límite razonable.
- 🚩 Señales de alarma: un `GET` nuevo que devuelve `List<…>` de algo que crece cada día (ej. "todas mis sesiones");
  un parámetro `size` sin máximo; un bucle de consultas por elemento (N+1) sobre listas cuyo tamaño controla el usuario.
- `/auth/**` está limitado a 10 intentos por IP y minuto (`AuthRateLimitFilter`, 429 con `Retry-After`; `docs/spring-security.md § 12`).
  El resto del API no tiene límite: señálalo si el cambio añade un endpoint público costoso fuera de `/auth/**`, o si
  quita o relaja el filtro.

## S10 · Los tests demuestran la regla de seguridad — todos

- Endpoint con dueño → un caso en `security/OwnershipIntegrationTest`: el usuario B usa el id del usuario A → **404**
  (y en escrituras: los datos de A no cambian). En listados: la lista de B no contiene elementos de A.
- Mismo mensaje para ajeno e inexistente (`should_returnSameMessage_when_programIsForeignOrDoesNotExist`).
- Request con un id referenciado ajeno (S3) → 404, y 404-no-409 cuando además fallaría una regla de negocio
  (`should_return404NotConflict_when_userBCreatesSessionOnDateAlreadyLoggedByUserA`).
- Endpoint con `@PreAuthorize` → al estilo de `CatalogAuthorizationIntegrationTest`: USER → 403 con `ErrorResponse`, ADMIN → 2xx.
  Usa `jwt().authorities(new SimpleGrantedAuthority("ROLE_…"))` y `jwt().jwt(j -> j.subject(id))`.
- 🚩 Señales de alarma: un endpoint nuevo con dueño que solo tiene tests unitarios (Mockito no detecta una consulta equivocada);
  tests que mockean `CurrentUser` pero nunca verifican que el repositorio se llamó con el id del usuario.

---

## Referencia rápida: el olor a BOLA

La regresión más probable en este proyecto. En un diff, busca estas llamadas sobre entidades con dueño
(`Program`, `Routine`, `RoutineExercise`, `ExerciseSet`, `WorkoutSession`, `LoggedExercise`, `LoggedSet`, `Measure`):

```
findById(   findAll(   existsById(   deleteById(   getReferenceById(   @Query(
```

Cada aparición debe filtrar por usuario o ir precedida (en el mismo método del servicio) de una comprobación
de dueño de su padre. Si no cumple ninguna de las dos, es un hallazgo de S2/S3.
