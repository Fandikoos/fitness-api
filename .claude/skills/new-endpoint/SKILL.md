---
name: new-endpoint
description: Use when creating or modifying a REST endpoint in fitness-api (controller, DTO, service, validator, mapper, or Flyway migration). Covers the full layered pattern: records as DTOs, MapStruct mappers, dedicated validator classes, service interface + impl, OpenAPI annotations, and GlobalExceptionHandler — never try/catch in controllers.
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

## 6. Exception handling

Exceptions flow upward and are caught centrally:

| Exception                  | HTTP | When to throw                              |
|----------------------------|------|--------------------------------------------|
| `EntityNotFoundException`  | 404  | Lookup by id returns nothing               |
| `BusinessValidationException` | 422 | Request is self-contradictory              |
| `ConflictException`        | 409  | Conflicts with existing state in the DB    |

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

## 9. Code comments (in Spanish)

- Explain the **why**, not the what. Good targets: `@Transactional` usages, `ignore` mappings in MapStruct, cascade decisions, `Optional` patterns, `@Builder.Default` on collections.
- One short line or a brief Javadoc block is enough. No multi-paragraph comments.
