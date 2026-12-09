---
name: new-endpoint
description: Úsala al crear o modificar un endpoint REST en fitness-api (controller, DTO, servicio, validador, mapper o migración Flyway). Cubre el patrón completo por capas: records como DTOs, mappers de MapStruct, clases de validación dedicadas, servicio interfaz + impl, anotaciones OpenAPI, autorización por roles con @PreAuthorize, filtro de dueño en la consulta, GlobalExceptionHandler (nunca try/catch en los controllers) y añadir la petición a la colección Gym Tracker de Postman.
---

# Nuevo endpoint — checklist del patrón de fitness-api

Lee `references/example-workout-session.md` para ver un recorrido completo de punta a punta con código real del proyecto.

Al terminar, repasa el cambio con la skill `security-revision-api` (checklist de seguridad `S1`–`S10`).

---

## 1. DTOs (`dto/`)

- Request: un **record** de Java con anotaciones de Bean Validation (`@NotNull`, `@Size`, `@PastOrPresent`, …).
- Si el request contiene una lista anidada (ej. los ejercicios de una sesión), anótala con `@NotEmpty` y `@Valid` para que las validaciones se propaguen a cada elemento.
- El request **nunca** lleva campos que decide el servidor (`userId`, `role`, `id`, `createdAt`…): el dueño sale del JWT.
- Response: también un record plano, sin Lombok ni referencias JPA. Expón solo lo que necesita el cliente; nunca la entidad directamente.
- Modelo: `WorkoutSessionRequest` / `WorkoutSessionResponse`.

## 2. Mapper (`mapper/`)

- Interfaz anotada con `@Mapper(componentModel = "spring")`.
- Incluye siempre `toResponse(Entity)`, `toEntity(Request)` y **`toResponseList(List<Entity>)`**: MapStruct reutiliza internamente el método unitario.
- Si un campo no se puede sacar solo del request (ej. se busca en la BD desde el servicio, es un timestamp del servidor o es el dueño `user`), márcalo con `@Mapping(target = "campo", ignore = true)` en `toEntity`.
- Explica cada `ignore` con un comentario breve en línea: **por qué** lo pone el servicio, no qué es.
- Modelo: `WorkoutSessionMapper`.

## 3. Validador (`validation/`)

- Una clase `@Component` por dominio. El servicio la llama; el validador lanza la excepción adecuada.
- Usa `ConflictException` (→ 409) cuando el conflicto es con datos existentes (registro duplicado, choque de estado).
- Usa `BusinessValidationException` (→ 422) cuando el request es contradictorio en sí mismo aunque esté bien formado.
- `EntityNotFoundException` (→ 404) la lanza el **servicio**, no el validador (es un fallo de búsqueda, no una regla de negocio).
- Modelo: `WorkoutSessionValidator`.

## 4. Servicio (`service/`)

- Siempre una pareja **interfaz + `Impl`**.
- El `@Transactional` a nivel de clase en el `Impl` cubre las escrituras por defecto.
- Todo método de solo lectura lo sobrescribe con `@Transactional(readOnly = true)`: habilita réplicas de lectura y desactiva el dirty checking.
- Cuando un resultado puede faltar legítimamente (no es un error), devuelve `Optional<Response>`. El controller mapea vacío → 204 y presente → 200. **No** lances una excepción para un resultado opcional.
- **Datos con dueño:** obtén el usuario con `currentUser.idUser()` y filtra **en la consulta** (`findByIdAndUserId`, `findByIdAndProgramUserId`…), nunca `findById` + comprobación en Java. Lo ajeno responde 404 con el mismo mensaje que lo inexistente.
- Los ids de otros recursos que llegan en el request (`routineId`, `programId`) también se cargan con filtro de dueño, y **antes** de llamar al validador (si no, un 409 filtra datos ajenos).
- Al crear, asigna el dueño desde el JWT: `entity.setUser(userRepository.getReferenceById(currentUser.idUser()))`.
- Modelo: `WorkoutSessionServiceImpl`.

## 5. Controller (`controller/`)

- Ruta base: `ApiConfig.API_BASE_URL + "nombre-recurso"` (nunca hardcodees el prefijo).
- Anotaciones OpenAPI obligatorias en **todos** los endpoints:
  - `@Tag(name, description)` en la clase.
  - `@Operation(summary)` en cada método.
  - Un `@ApiResponse` por cada código HTTP relevante (forma repetible, sin el wrapper `@ApiResponses`).
- **Nunca** uses `try/catch` aquí: `GlobalExceptionHandler` gestiona todas las excepciones y devuelve `ErrorResponse`.
- Para respuestas `Optional`: `.map(ResponseEntity::ok).orElse(ResponseEntity.noContent().build())`.
- Modelo: `WorkoutSessionController`.

### 5.1 Autorización (quién puede llamarlo)

Decide para **cada** endpoint en cuál de estos casos está:

| Caso | Qué hacer | Ejemplo |
|---|---|---|
| Público (sin token) | Añade la ruta a `PUBLIC_PATHS` en `SecurityConfig` | `/auth/**` |
| Cualquier usuario autenticado, datos propios | Nada en el controller; filtra por dueño **en la consulta** con `CurrentUser.idUser()` (404 para datos ajenos) | Programas, sesiones |
| Requiere un rol | `@PreAuthorize("hasRole('ADMIN')")` en el método del controller + `@ApiResponse(responseCode = "403", ...)` | Escritura del catálogo (`ExerciseTemplateController`) |

- Las reglas de rol van **en el método del endpoint** con `@PreAuthorize` (activado por `@EnableMethodSecurity`), **nunca** como `requestMatchers(...).hasRole(...)` en `SecurityConfig`: la regla debe estar junto al código que protege. `SecurityConfig` solo decide público vs autenticado.
- Escribe la expresión literal (`"hasRole('ADMIN')"`), sin constantes: la idea es leer de un vistazo qué exige el endpoint.
- No gestiones tú el 403: `GlobalExceptionHandler.handleAccessDenied` convierte la `AccessDeniedException` en un 403 con `ErrorResponse`.
- Si un recurso mezcla reglas (ej. GET para todos, POST/PUT/DELETE para ADMIN), anota solo los métodos restringidos.
- Contexto y porqué: `docs/spring-security.md § 11`.

## 6. Manejo de excepciones

Las excepciones suben y se capturan de forma centralizada:

| Excepción                  | HTTP | Cuándo lanzarla                                |
|----------------------------|------|------------------------------------------------|
| `EntityNotFoundException`  | 404  | La búsqueda por id no devuelve nada (o es de otro usuario) |
| `BusinessValidationException` | 422 | El request se contradice a sí mismo           |
| `ConflictException`        | 409  | Choca con el estado existente en la BD         |
| `AccessDeniedException`    | 403  | Nunca a mano: la lanza `@PreAuthorize` (ver 5.1) |

`GlobalExceptionHandler` convierte cada una en `ErrorResponse`. **Nunca** añadas un `try/catch` nuevo en un controller o servicio para gestionarlas.

## 7. Migración Flyway (`db/migration/`)

- Obligatoria si el endpoint nuevo usa una tabla nueva, añade una columna o modifica restricciones.
- Nombre del fichero: `V<siguiente_número>__descripcion_breve.sql`. Mira los scripts existentes para elegir el número.
- `ddl-auto=validate` significa que **la app no arranca** si la entidad y el esquema no coinciden: añade siempre la migración cuando cambies una entidad.
- Nunca modifiques un script ya aplicado. Crea uno nuevo que corrija el anterior.

## 8. Tests (`test/…/service/impl/`)

- Usa `@ExtendWith(MockitoExtension.class)`: sin contexto de Spring ni BD.
- Mockea todas las dependencias con `@Mock` (incluido `CurrentUser`) e inyéctalas con `@InjectMocks`.
- Nombre de los tests: `should_doX_when_Y()`.
- Cubre como mínimo: **happy path** + **cada camino de excepción** (404, 409/422 según aplique).
- Verifica que los métodos que NO deben llamarse (ej. `repository.save`) nunca se invocan en los caminos de fallo con `verify(mock, never()).method(any())`.
- Construye las entidades con su `@Builder`: `@Builder.Default` inicializa las colecciones; los constructores directos las dejan a null y provocan NPEs.
- Nota: todavía no hay tests de controller con `@WebMvcTest` en el proyecto. Sáltalos por ahora o añade el primero como modelo.
- **Endpoints con `@PreAuthorize`** también necesitan un test de integración (`@SpringBootTest` + MockMvc + Testcontainers, en `test/…/security/`): sin el rol → 403 con `ErrorResponse`, con el rol → 2xx. Usa `jwt().authorities(new SimpleGrantedAuthority("ROLE_USER"))` / `"ROLE_ADMIN"`: un `jwt()` a secas solo lleva `SCOPE_read`. Este test es el que detecta un `@EnableMethodSecurity` olvidado o un handler de 403 que falta (los dos fallan sin avisar). Modelo: `CatalogAuthorizationIntegrationTest`.
- **Endpoints con dueño**: añade el caso "el usuario B no ve los datos del usuario A → 404" a `OwnershipIntegrationTest`.

## 9. Comentarios en el código (en español)

- Explica el **porqué**, no el qué. Buenos candidatos: usos de `@Transactional`, `ignore` en MapStruct, decisiones de cascade, patrones con `Optional`, `@Builder.Default` en colecciones.
- Basta con una línea corta o un Javadoc breve. Nada de comentarios de varios párrafos.
- Las explicaciones largas (flujos, diagramas, cómo funciona el framework) van a `docs/`; el comentario enlaza a la sección (ej. `docs/jwt.md § 6`).

## 10. Postman (colección **Gym Tracker**)

Todo endpoint nuevo o modificado tiene que estar en la colección de Postman, para poder probarlo a mano.

- **Dónde:** workspace *My Workspace* (`9cbe50a0-5bf2-4e9e-8f7e-0ea4cb7d5404`) → colección **Gym Tracker** (`30795432-b045e3b1-1303-4443-89bb-fb883075ac1e`). Búscala con `getCollections` si los ids cambian.
- **Carpeta:** una carpeta por controller, con el mismo nombre que su `@Tag` (`Auth`, `Programs`, `Routines`, `Exercise Templates`, `Workout Sessions`). Saca el id de la carpeta con `getCollection` y crea la petición dentro con `createCollectionRequest` (parámetro `folder`).
- **Carpeta nueva (controller nuevo):** no hay herramienta para "crear carpeta"; hace falta `putCollection` con la colección **entera**. Descárgala antes con `model=full` y reenvía **cada elemento existente con su `id`**: los elementos enviados sin `id` se borran y se vuelven a crear. Compruébalo después con `getCollection`.
- **Formato de la petición** (igual que las existentes):
  - Nombre en inglés, en imperativo: `Create Program`, `Find Routine by ID`…
  - URL con la variable: `{{baseUrl}}/api/workout-service/<recurso>` (nunca `localhost` hardcodeado).
  - Cabecera `Content-Type: application/json` y un body de ejemplo realista (JSON raw) para POST/PUT, válido según la Bean Validation del record de request.
  - Descripción con los códigos de estado relevantes (los mismos que las anotaciones `@ApiResponse`).
- **Auth:** la colección envía `Authorization: Bearer {{accessToken}}` (lo rellena `Auth → Login`). Los endpoints protegidos lo heredan: no les pongas auth. Los endpoints públicos (en `PUBLIC_PATHS`) usan `auth: noauth`. En los endpoints con rol, indica en la descripción qué rol exigen (ej. "Requires ADMIN — 403 otherwise").
- **Nunca** pongas credenciales ni tokens reales en la colección: `{{accessToken}}` se queda vacío en la colección guardada.
