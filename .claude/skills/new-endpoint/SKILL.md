---
name: new-endpoint
description: Use when creating or modifying a REST endpoint in fitness-api (controller, DTO, service, validator, mapper, or Flyway migration). Covers the full layered pattern: records as DTOs, MapStruct mappers, dedicated validator classes, service interface + impl, OpenAPI annotations, role-based authorization with @PreAuthorize, GlobalExceptionHandler — never try/catch in controllers — and adding the request to the Gym Tracker Postman collection.
---

# New Endpoint — fitness-api pattern checklist

Read `references/example-workout-session.md` for a full end-to-end walkthrough with real code from the project.

---

## 1. DTOs (`dto/`)

- Request: a Java **record** with Bean Validation annotations (`@NotNull`, `@Size`, `@PastOrPresent`, …).
- If the request contains a nested list (e.g. exercises inside a session), annotate it with both `@NotEmpty` and `@Valid` so validations cascade into each element.
- Response: also a plain record — no Lombok, no JPA references. Expose only what the client needs; never expose the entity directly.
- Model: `WorkoutSessionRequest` / `WorkoutSessionResponse`.

## 2. Mapper (`mapper/`)

- Interface annotated with `@Mapper(componentModel = "spring")`.
- Always include `toResponse(Entity)`, `toEntity(Request)`, and **`toResponseList(List<Entity>)`** — MapStruct reuses the single-item method internally.
- If a field cannot be derived from the request alone (e.g. it is fetched from the DB in the service, or it is a server-side timestamp), mark it `@Mapping(target = "field", ignore = true)` on `toEntity`.
- Explain each `ignore` with a brief inline comment: **why** the service sets it, not what it is.
- Model: `WorkoutSessionMapper`.

## 3. Validator (`validation/`)

- One `@Component` class per domain. The service calls it; the validator throws the right exception.
- Use `ConflictException` (→ 409) when the conflict is with existing data (duplicate record, state collision).
- Use `BusinessValidationException` (→ 422) when the request is internally contradictory but technically well-formed.
- `EntityNotFoundException` (→ 404) is thrown by the **service**, not the validator (it's a lookup failure, not a business rule).
- Model: `WorkoutSessionValidator`.

## 4. Service (`service/`)

- Always a **interface + `Impl`** pair.
- Class-level `@Transactional` on the `Impl` covers writes by default.
- Every read-only method must override with `@Transactional(readOnly = true)` — this enables read replicas and disables dirty-checking.
- When a result may legitimately be absent (not an error), return `Optional<Response>`. The controller maps empty → 204, present → 200. Do **not** throw an exception for an optional result.
- Model: `WorkoutSessionServiceImpl`.

## 5. Controller (`controller/`)

- Base path: `ApiConfig.API_BASE_URL + "resource-name"` (never hardcode the prefix).
- Required OpenAPI annotations on **every** endpoint:
  - `@Tag(name, description)` on the class.
  - `@Operation(summary)` on each method.
  - One `@ApiResponse` per relevant HTTP status code (use the repeatable form, not the `@ApiResponses` wrapper).
- **Never** use `try/catch` here — `GlobalExceptionHandler` handles all exceptions and returns `ErrorResponse`.
- For `Optional` responses: use `.map(ResponseEntity::ok).orElse(ResponseEntity.noContent().build())`.
- Model: `WorkoutSessionController`.

### 5.1 Authorization (who may call it)

Decide for **each** endpoint which of these it is:

| Case | What to do | Example |
|---|---|---|
| Public (no token) | Add the path to `PUBLIC_PATHS` in `SecurityConfig` | `/auth/**` |
| Any authenticated user, own data | Nothing in the controller; filter by owner **in the query** via `CurrentUser.idUser()` (404 for others' data) | Programs, sessions |
| Requires a role | `@PreAuthorize("hasRole('ADMIN')")` on the controller method + `@ApiResponse(responseCode = "403", ...)` | Catalog writes (`ExerciseTemplateController`) |

- Role rules go **on the endpoint method** with `@PreAuthorize` (enabled by `@EnableMethodSecurity`), **never** as `requestMatchers(...).hasRole(...)` in `SecurityConfig`: the rule must sit next to the code it protects. `SecurityConfig` only decides public vs authenticated.
- Write the expression literally (`"hasRole('ADMIN')"`), no constants — the point is reading what the endpoint requires at a glance.
- Don't handle the 403 yourself: `GlobalExceptionHandler.handleAccessDenied` turns the `AccessDeniedException` into a 403 `ErrorResponse`.
- If a resource mixes rules (e.g. GET for everyone, POST/PUT/DELETE for ADMIN), annotate only the restricted methods.
- Background and why: `docs/spring-security.md § 11`.

## 6. Exception handling

Exceptions flow upward and are caught centrally:

| Exception                  | HTTP | When to throw                              |
|----------------------------|------|--------------------------------------------|
| `EntityNotFoundException`  | 404  | Lookup by id returns nothing               |
| `BusinessValidationException` | 422 | Request is self-contradictory              |
| `ConflictException`        | 409  | Conflicts with existing state in the DB    |
| `AccessDeniedException`    | 403  | Never thrown by hand — `@PreAuthorize` throws it (see 5.1) |

The `GlobalExceptionHandler` maps each to `ErrorResponse`. **Never** add a new `try/catch` in a controller or service to handle these.

## 7. Flyway migration (`db/migration/`)

- Required if the new endpoint touches a new table, adds a column, or modifies constraints.
- File name: `V<next_number>__brief_description.sql`. Check existing scripts to pick the right number.
- `ddl-auto=validate` means **the app won't start** if the entity and the schema diverge — always add the migration when you change an entity.
- Never modify an already-applied migration script. Create a new one that corrects the previous.

## 8. Tests (`test/…/service/impl/`)

- Use `@ExtendWith(MockitoExtension.class)` — no Spring context, no DB needed.
- Mock all dependencies with `@Mock`; inject them with `@InjectMocks`.
- Test naming: `should_doX_when_Y()`.
- Cover at minimum: **happy path** + **each exception path** (404, 409/422 as applicable).
- Verify that methods that must NOT be called (e.g. `repository.save`) are never invoked on failure paths with `verify(mock, never()).method(any())`.
- Build entities via their `@Builder` — `@Builder.Default` initializes collection fields; direct constructors leave them null and cause NPEs.
- Note: `@WebMvcTest` controller tests do not exist yet in the project. Skip for now or add the first one as a model for future work.
- **Endpoints with `@PreAuthorize`** also need an integration test (`@SpringBootTest` + MockMvc + Testcontainers, under `test/…/security/`): without the role → 403 with `ErrorResponse`, with the role → 2xx. Use `jwt().authorities(new SimpleGrantedAuthority("ROLE_USER"))` / `"ROLE_ADMIN"` — plain `jwt()` only carries `SCOPE_read`. This test is what catches a forgotten `@EnableMethodSecurity` or a missing 403 handler (both fail silently). Model: `CatalogAuthorizationIntegrationTest`.
- **Owner-scoped endpoints**: add the "user B can't see user A's data → 404" case to `OwnershipIntegrationTest`.

## 9. Code comments (in Spanish)

- Explain the **why**, not the what. Good targets: `@Transactional` usages, `ignore` mappings in MapStruct, cascade decisions, `Optional` patterns, `@Builder.Default` on collections.
- One short line or a brief Javadoc block is enough. No multi-paragraph comments.
- Long explanations (flows, diagrams, how the framework works) go to `docs/`; the comment links to the section (e.g. `docs/jwt.md § 6`).

## 10. Postman (colección **Gym Tracker**)

Every new or modified endpoint must be reflected in the Postman collection, so it can be tried by hand.

- **Where:** workspace *My Workspace* (`9cbe50a0-5bf2-4e9e-8f7e-0ea4cb7d5404`) → collection **Gym Tracker** (`30795432-b045e3b1-1303-4443-89bb-fb883075ac1e`). Look it up with `getCollections` if the ids ever change.
- **Folder:** one folder per controller, named like its `@Tag` (`Auth`, `Programs`, `Routines`, `Exercise Templates`, `Workout Sessions`). Get the folder id with `getCollection` and create the request inside it with `createCollectionRequest` (`folder` param).
- **New folder (new controller):** there is no "create folder" tool; it requires `putCollection` with the **whole** collection. Fetch it first with `model=full` and resend **every existing item with its `id`** — items sent without `id` are deleted and recreated. Verify afterwards with `getCollection`.
- **Request format** (same as the existing ones):
  - Name in English, imperative: `Create Program`, `Find Routine by ID`…
  - URL with the variable: `{{baseUrl}}/api/workout-service/<resource>` (never `localhost` hardcoded).
  - `Content-Type: application/json` header and a realistic example body (raw JSON) for POST/PUT, valid against the request record's Bean Validation.
  - Description with the relevant status codes (same ones as the `@ApiResponse` annotations).
- **Auth:** the collection sends `Authorization: Bearer {{accessToken}}` (filled by `Auth → Login`). Protected endpoints inherit it — don't set auth on them. Public endpoints (in `PUBLIC_PATHS`) use `auth: noauth`. For role-restricted endpoints, say in the description which role is required (e.g. "Requires ADMIN — 403 otherwise").
- **Never** put real credentials or tokens in the collection: `{{accessToken}}` stays empty in the stored collection.
