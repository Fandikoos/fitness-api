# Rutina Gym Tracker

## Qué es este proyecto
Proyecto personal de aprendizaje de microservicios con Spring Boot 4 + Angular.
Objetivo principal: aprender arquitectura de microservicios de forma práctica,
no shippear un producto. Prioriza claridad y buenas prácticas sobre velocidad.

## Stack
- Backend: Java 21, Spring Boot 4.1, Spring Data JPA, MySQL
- Mapeo: MapStruct 1.6.3 (con lombok-mapstruct-binding)
- Migraciones: Flyway (scripts en `src/main/resources/db/migration/`)
- Frontend: Angular 22, standalone components (en desarrollo)
- Infra: Docker Compose (local y producción), RabbitMQ (mensajería asíncrona entre servicios) — pendiente
- Testing: JUnit 5, Mockito, Testcontainers (MySQL)

## Arquitectura
- `workout-service`: gestión de rutinas, ejercicios, series, sesiones de entrenamiento y medidas corporales
- `progress-service`: gráfica de 1RM estimado por ejercicio y récords personales; guarda su propia copia de las series, recibida por eventos — pendiente
- `gateway`: API Gateway (Spring Cloud Gateway, variante WebMVC) detrás de Caddy — pendiente
- Cada microservicio tiene su propio schema y usuario de MySQL, en la misma instancia

Decisiones de la siguiente etapa (registro en `docs/adr/`; salvo que se indique, nada de esto está implementado todavía):
- `workout-service` publica un evento por sesión (`CREATED`/`UPDATED`/`DELETED`) con Transactional Outbox; no hay HTTP entre servicios (ADR-0001)
- El consumidor es idempotente y descarta eventos antiguos con `lastEventId` por sesión; reintentos limitados y Dead Letter Queue
- Carga inicial del histórico con un endpoint protegido que escribe en la outbox
- JWT con RS256 (implementado): `workout-service` firma con la clave privada y los demás servicios validarán solo con la pública (ADR-0005)
- Monorepo: cada servicio en su carpeta, con su workflow de CI (`ci-workout.yml`; el filtro `paths` va solo en el push a `main`, nunca en los PR, porque `test-workout` es un check obligatorio); la configuración de plataforma (Compose, `Caddyfile`, `.env`, `ops/`) está en la raíz (implementado; ADR-0007)
- IA: aplazada, sin decidir

Orden de implementación: RS256 (hecho) → configuración a la raíz (hecho) → CI por servicio (hecho) → `progress-service` vacío → gateway → RabbitMQ y consumidor → outbox y publicador → carga inicial → gráfica de 1RM (API y Angular) → récords.

### Modelo actual (workout-service)
**Planificación (definición de rutinas):**
- `ProgramEntity` → programa de entrenamiento (nombre, descripción, active, user). Solo puede haber uno activo a la vez por usuario.
- `RoutineEntity` → un día de rutina (nombre, día de la semana, descripción). Pertenece siempre a un Program (obligatorio desde V10).
- `ExerciseTemplateEntity` → catálogo de ejercicios disponibles (nombre, grupo muscular, imageUrl, videoUrl). Independiente de cualquier rutina; se reutiliza en varias.
- `RoutineExerciseEntity` → asignación de un ejercicio del catálogo a una rutina concreta (orden, notas, lista de series). Es la entidad "puente" entre Routine y ExerciseTemplate.
- `ExerciseSetEntity` → serie planificada (numberSet, weightKg, reps, RPE). Pertenece a un RoutineExercise.

**Registro de sesiones (ejecución real):**
- `WorkoutSessionEntity` → sesión de entrenamiento realizada (fecha, nombre de rutina, notas, createdAt, user). El dueño va en la propia sesión, no se hereda de la rutina (`routine_id` es nullable con `ON DELETE SET NULL`).
- `LoggedExerciseEntity` → ejercicio ejecutado en una sesión (orden, notas). Referencia a ExerciseTemplate.
- `LoggedSetEntity` → serie ejecutada (weightKg, reps, RPE). Pertenece a un LoggedExercise.

**Medidas corporales:**
- `MeasureEntity` → registro de medidas de un usuario en un momento concreto (weightKg, bicepsCm, waistCm, hipCm, chestCm, neckCm, thighCm, measuredAt, user). Columnas fijas y opcionales, pero cada registro exige al menos una (`MeasureValidator`, 422). Puede haber varios registros al día (sin constraint única).
- Endpoints en `/measures`: `POST`, `GET ?from&to` (ambos días incluidos, de más antigua a más reciente), `PUT /{id}` (reemplaza el registro completo: la medida que no llega queda a `null`; la fecha no cambia) y `DELETE /{id}`.
- En el `GET`, `from` ≤ `to` y ambas fechas entre 2000 y 2100 (422).
- `measuredAt` la pone siempre el servidor al crear (hora de España, `Clock` + `ZoneId businessZone` de `ClockConfig`): el request no lleva fecha y el `PUT` no la cambia.
- La altura va en `UserEntity.heightCm` (cambia poco en un adulto). Pendiente: ningún endpoint la lee ni la modifica todavía.

**Usuarios y seguridad:**
- `UserEntity` → usuario (email único, passwordHash con `DelegatingPasswordEncoder`, displayName, `Role` USER/ADMIN, heightCm opcional). No implementa `UserDetails`: el adaptador `security/SecurityUser` lo envuelve. Login con `POST /auth/login` → JWT RS256 (1 h; claves PEM en `JWT_PRIVATE_KEY_PATH` y `JWT_PUBLIC_KEY_PATH`); el resto de endpoints exigen `Authorization: Bearer` (ver `docs/jwt.md`).
- Protección de `/auth/**` (ver `docs/spring-security.md` § 12): el registro exige `inviteCode` = `app.auth.invite-code` (`INVITE_CODE` en prod, `gym-dev` en dev; `InviteCodeValidator`, comparación en tiempo constante, 403 si no coincide, comprobado antes que el email). `AuthRateLimitFilter` (Bucket4j + Caffeine, en memoria: una sola instancia) limita a 10 intentos por IP y minuto → 429 con `Retry-After`; la IP real llega de Caddy vía `X-Forwarded-For` con `server.forward-headers-strategy=native`. En los tests de integración que llaman a `/auth/**`, cada test usa su propia IP (`setRemoteAddr`) para no agotar el límite.

**Propiedad de los datos (multiusuario):**
- El dueño (`user_id`) solo se guarda en la raíz de cada árbol: `programs`, `workout_sessions` y `measures` (sin hijos). Rutinas, ejercicios y series lo heredan de su programa (`routines.program_id` es NOT NULL); los hijos de una sesión, de la sesión. El catálogo (`ExerciseTemplate`) es compartido y no tiene dueño.
- Los servicios obtienen el usuario con `security/CurrentUser.idUser()` (lee el `sub` del JWT) y filtran **en la consulta** (`findByIdAndUserId`, `findByIdAndProgramUserId`...), nunca con `findById` + comprobación en Java.
- Un recurso de otro usuario responde **404 con el mismo mensaje** que uno inexistente (no 403), para no revelar que existe (BOLA / OWASP API1). La comprobación de dueño va **antes** que los validadores de negocio, para que un 409 no filtre datos ajenos.
- Al crear, el dueño sale del JWT (`userRepository.getReferenceById(currentUser.idUser())`), nunca del request.
- "Solo un programa activo" es por usuario.
- Tests de propiedad en `security/OwnershipIntegrationTest` (usuarios A y B con `jwt().jwt(j -> j.subject(id))`).

Jerarquías completas:
```
Program 1──N Routine 1──N RoutineExercise ──→ ExerciseTemplate
                                    │
                                    └──N ExerciseSet

WorkoutSession 1──N LoggedExercise ──→ ExerciseTemplate
                           │
                           └──N LoggedSet
```
Todas las relaciones padre→hijo usan `cascade ALL, orphanRemoval`.

## Cómo trabajar en este proyecto (IMPORTANTE)

Este es un proyecto de aprendizaje, así que:

- **Comenta el código explicando el "por qué", no solo el "qué"**. Especialmente
  en anotaciones de Spring (@Transactional, @Service, etc.) explica brevemente
  qué hace y por qué se usa ahí.
- **Comentarios breves (1–3 líneas)**: el "por qué" de esa línea concreta. Las explicaciones
  largas (flujos, diagramas, comparativas, cómo funciona el framework) van a `docs/`, y el
  comentario enlaza a la sección (ej. `docs/jwt.md § 6`).
- **Si usas un patrón o librería nueva** (Resilience4j, Testcontainers, RabbitMQ
  producers/consumers, MapStruct...), añade un comentario corto con el concepto
  detrás, no solo el código.
- Sigue principios SOLID y arquitectura por capas estándar en Spring
  (controller → service → repository), sin atajos.
- Antes de implementar algo complejo (ej. comunicación entre microservicios,
  circuit breaker), explícame brevemente las opciones y el porqué de la elegida
  antes de escribir el código.
- Prefiero que me preguntes si algo es ambiguo antes de asumir — quiero
  entender las decisiones, no solo que "funcione".

## Convenciones de código
- Lombok para reducir boilerplate en entidades (@Builder, @Getter, @Setter...)
- DTOs como records de Java (inmutables, sin Lombok)
- DTOs separados de entidades JPA (nunca exponer entidades directamente en el API)
- MapStruct para mappers (interfaces con @Mapper, componentModel = "spring").
  Incluir siempre `toResponseList(List<Entity>)` para mapeo de listas — MapStruct
  reutiliza el `toResponse()` unitario internamente
- Services: interfaz + implementación (ej. RoutineService → RoutineServiceImpl)
- Validaciones de negocio en clases dedicadas bajo `validation/` (ej. `RoutineValidator`, `WorkoutSessionValidator`)
- Nombres de tests: `should_doX_when_Y()`
- Commits en español, formato: `tipo: descripción breve` (feat, fix, refactor, docs)
- GitHub Flow (ver `README.md`): ramas de feature desde `main`, PR para mergear — nunca push directo a `main`

## Migraciones Flyway
- Cada cambio de esquema requiere un nuevo script `VN__descripcion.sql` en `db/migration/`
- Nunca modificar un script ya aplicado; crear uno nuevo que corrija el anterior
- Migraciones actuales hasta V12 (V9 crea la tabla `users` para Spring Security; V10 añade `user_id` a `programs` y `workout_sessions` y hace `routines.program_id` NOT NULL; V11 deja a `NULL` el `image_url` de todo el catálogo `exercise_templates`, sin cambiar el esquema; V12 crea la tabla `measures` y añade `users.height_cm`)

## Documentación OpenAPI (Swagger)
- Librería: `springdoc-openapi-starter-webmvc-ui` (versión 3.3.0, compatible con Spring Boot 4)
- Configuración central en `config/OpenApiConfig.java` (título, descripción, versión del servicio)
- **Todo controller nuevo debe documentarse** con estas anotaciones obligatorias:
  - `@Tag(name = "...", description = "...")` en la clase → agrupa los endpoints en Swagger UI
  - `@Operation(summary = "...")` en cada método → describe qué hace el endpoint
  - `@ApiResponse(responseCode = "...", description = "...")` por cada código HTTP relevante
    (repetir la anotación directamente, sin el wrapper `@ApiResponses({...})` — es `@Repeatable`)
- Los DTOs (records) **no requieren** anotaciones; springdoc los introspecciona automáticamente.
  Añadir `@Schema` en un campo solo si el nombre es ambiguo o se quiere añadir un ejemplo.
- Swagger UI disponible en: `http://localhost:8080/swagger-ui.html`

## Seguridad (para aprender)
- Nunca escribas credenciales, contraseñas o secrets directamente en código o
  ficheros de configuración versionados. Usa siempre variables de entorno con ${VAR_NAME}

## Comandos
`docker compose` se ejecuta desde la **raíz del repo** (ahí están los compose y el `.env`); `./mvnw`, desde **`workout-service/`**.
- Levantar MySQL local: `docker compose up -d` (proyecto `workout-service`, fijado con `name:`: no cambiarlo o MySQL arranca vacío)
- Tests: `./mvnw test`
- Arrancar servicio: `DB_USERNAME=root DB_PASSWORD=admin JWT_PRIVATE_KEY_PATH=keys/jwt-private.pem JWT_PUBLIC_KEY_PATH=keys/jwt-public.pem ./mvnw spring-boot:run` (claves: `docs/setup-prod.md` § 7)
- Solo compilar (útil para verificar MapStruct): `./mvnw compile`
- Stack de producción en local (MySQL con volumen + API en `prod` + front de `../fitness-web` + Caddy en `:80`; solo Caddy publica puertos): `docker compose -f compose.prod.yaml -f compose.build.yaml up -d --build` (variables en `.env`, plantilla en `.env.example`; ver `docs/setup-prod.md`). `compose.prod.yaml` solo usa imágenes de GHCR (`ghcr.io/fandikoos/fitness-api:${API_TAG}` y `fitness-web:${WEB_TAG}`) y es el del servidor; `compose.build.yaml` añade el `build:` para el PC (las imágenes publicadas son solo arm64)
- Publicación: el job `publish` de `.github/workflows/ci-workout.yml` (solo en push a `main` que toque `workout-service/` o el propio workflow, tras `test-workout`) construye la imagen en un runner ARM y la sube a GHCR con tags `sha-<7>` y `latest`, usando el `GITHUB_TOKEN` (sin secretos propios)
- Despliegue: el job `deploy` de `ci-workout.yml` (tras `publish`) llama a `.github/workflows/deploy.yml` (reutilizable y lanzable a mano con un servicio y un tag para el rollback): SSH como `deploy` (clave con `command=` forzado → `sudo -u dani ops/deploy.sh <api|web|progress|gateway> <sha-xxxxxxx>`), que cambia el tag en el `.env`, `pull` + `up --wait` y vuelve solo al tag anterior si no queda healthy; después prueba de humo por HTTPS. Secretos `SSH_KEY` y `SSH_KNOWN_HOSTS` en el environment `production`. Ver `docs/runbook-servidor.md` § 13. Las migraciones de Flyway deben ser compatibles hacia atrás (expand and contract) para que el rollback funcione

## Manejo de errores
- Excepciones custom en `workout-service/src/main/java/com/fitness/workout/exception/`:
  - `EntityNotFoundException` → entidad no encontrada (404)
  - `BusinessValidationException` → regla de negocio violada (422)
  - `ConflictException` → conflicto de estado (409, ej. activar un programa cuando ya hay uno activo)
  - `InvalidInviteCodeException` → código de invitación del registro incorrecto (403)
- `GlobalExceptionHandler` (`config/`) centraliza el mapeo de excepciones a respuestas HTTP con `ErrorResponse`.

## Qué revisar en un PR
Lista de checks para cualquier PR (lo usa también la revisión automática de Claude en CI):

- **Tests**: nombres en formato `should_X_when_Y()`, cubren el happy path y al menos un caso de error
- **Transacciones**: métodos de solo lectura llevan `@Transactional(readOnly = true)`
- **DTOs**: ninguna entidad JPA se expone directamente en el API; todo pasa por records
- **Swagger**: todo endpoint nuevo tiene `@Operation` y al menos un `@ApiResponse`
- **Flyway**: si se modifica una entidad que cambia el esquema, acompaña un script `VN__...sql`
- **Secrets**: ningún valor hardcodeado de credenciales, URLs de producción ni tokens en código
- **Seguridad de la API**: si el PR toca controllers, servicios, repositorios, DTOs, mappers, entidades,
  `config/` o `security/`, aplica el checklist `S1`–`S10` de `.claude/skills/security-revision-api/SKILL.md`
  (léelo entero) y cita el punto incumplido en cada hallazgo (ej. "S2 · API1 BOLA: `findById` sin filtrar por usuario").
  Bloqueantes: S1, S2, S3 y S5

## Documentación
- `docs/adr/`: decisiones de arquitectura (ADR); empezar por su `README.md`
- `docs/mapstruct.md`: guía de MapStruct y cómo funcionan los mappers del proyecto
- `docs/setup-local.md`: instrucciones de setup local
- `docs/setup-prod.md`: imagen Docker de producción del backend (.dockerignore, usuario no root, healthcheck, memoria JVM, zona horaria) y cómo probarla en local
- `docs/runbook-servidor.md`: servidor de producción en Oracle Cloud (instancia ARM, IP reservada, SSH endurecido, firewall en dos capas, Docker, DuckDNS `forja-gym.duckdns.org`), cómo recrearlo y cómo desplegar la app a mano (clonar, `.env`, `pull` desde GHCR, actualizar por tag, borrar datos, consultar la BD) y backups/monitorización (§ 12: `ops/backup.sh` y `restore.sh` probados, cron diario, bucket de Object Storage con instance principal sin permiso de borrado, límite de logs `x-logging` en `compose.prod.yaml`, UptimeRobot)
- `docs/exceptions.md`: manejo de excepciones y GlobalExceptionHandler
- `docs/spring-annotations.md`: referencia de anotaciones Spring usadas en el proyecto
- `docs/spring-ioc-container.md`: contenedor IoC, beans, singletons e inyección de dependencias (leer antes que `spring-annotations.md`)
- `docs/hibernate-jpa.md`: notas sobre JPA, dirty checking, fetch types y cascades
- `docs/spring-security.md`: cadena de filtros, errores 401/403, registro, BCrypt/DelegatingPasswordEncoder, CORS, CSRF, tests de seguridad y protección de `/auth/**` (código de invitación y rate limiting, § 12)
- `docs/jwt.md`: qué es un JWT, firma y secreto, encoder/decoder, login, roles, depuración y refresh tokens
