# Reference: WorkoutSession — full end-to-end walkthrough

This document traces one complete feature — recording a training session — through every layer of the project. Use it as the concrete template when the `SKILL.md` checklist needs detail.

---

## 1. Request DTO

**File:** `dto/WorkoutSessionRequest.java`

```java
public record WorkoutSessionRequest(

        @NotNull(message = "La fecha de la sesión no puede ser nula")
        @PastOrPresent(message = "La fecha de la sesión no puede ser futura")
        LocalDate sessionDate,

        @NotNull(message = "El ID de la rutina no puede ser nulo")
        Long routineId,

        @Size(max = 500, message = "Las notas no pueden exceder los 500 caracteres")
        String notes,

        // @NotEmpty garantiza que haya al menos un ejercicio.
        // @Valid propaga la validación de Bean Validation a cada LoggedExerciseRequest.
        @NotEmpty(message = "Debe haber al menos un ejercicio registrado en la sesión")
        @Valid
        List<LoggedExerciseRequest> exercises
) {}
```

Key points:
- Record Java plano — sin Lombok, sin referencias JPA.
- `@Valid` en la lista anidada es obligatorio: sin él, las anotaciones dentro de `LoggedExerciseRequest` se ignoran silenciosamente.

---

## 2. Response DTO

**File:** `dto/WorkoutSessionResponse.java`

```java
public record WorkoutSessionResponse(
        Long id,
        LocalDate sessionDate,
        // Solo el id: la rutina puede renombrarse o borrarse después.
        // routineName es la "foto" del nombre tal como estaba el día del entreno.
        Long routineId,
        String routineName,
        String notes,
        LocalDateTime createdAt,
        List<LoggedExerciseResponse> exercises
) {}
```

---

## 3. Mapper

**File:** `mapper/WorkoutSessionMapper.java`

```java
// uses = {LoggedExerciseMapper.class} encadena mappers:
// WorkoutSessionMapper → LoggedExerciseMapper → ExerciseTemplateMapper + LoggedSetMapper.
// toResponse() convierte el árbol completo en una sola llamada.
@Mapper(componentModel = "spring", uses = {LoggedExerciseMapper.class})
public interface WorkoutSessionMapper {

    // routine.id → routineId. MapStruct genera la comprobación de null automáticamente:
    // si la sesión no tiene rutina, routineId sale null en vez de lanzar NPE.
    // Leer el id de un proxy LAZY no dispara ninguna consulta adicional:
    // Hibernate ya conoce la FK porque está en la propia fila de workout_sessions.
    @Mapping(source = "routine.id", target = "routineId")
    WorkoutSessionResponse toResponse(WorkoutSessionEntity entity);

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    // routine se busca en el servicio a partir de request.routineId()
    @Mapping(target = "routine", ignore = true)
    // routineName es la "foto" copiada de routine.getName() en el servicio —
    // no se confía en que el cliente lo envíe correctamente
    @Mapping(target = "routineName", ignore = true)
    // exercises se construyen en el servicio: cada uno necesita su ExerciseTemplateEntity
    // de la BD y debe enlazarse con la sesión. @Builder.Default deja la lista
    // inicializada (vacía) en vez de null.
    @Mapping(target = "exercises", ignore = true)
    WorkoutSessionEntity toEntity(WorkoutSessionRequest request);

    // MapStruct reutiliza toResponse() internamente para mapear cada elemento de la lista.
    List<WorkoutSessionResponse> toResponseList(List<WorkoutSessionEntity> entities);
}
```

---

## 4. Validator

**File:** `validation/WorkoutSessionValidator.java`

```java
// Responsabilidad única: el servicio orquesta el flujo;
// el validador garantiza las reglas de negocio (SRP).
@Component
@AllArgsConstructor
public class WorkoutSessionValidator {

    private final WorkoutSessionRepository workoutSessionRepository;

    public void validateForCreate(WorkoutSessionRequest request) {
        validateNoSessionForRoutineAndDate(request.routineId(), request.sessionDate());
    }

    // ConflictException (→ 409) porque el conflicto es con un registro existente en la BD,
    // no con campos contradictorios dentro del propio request.
    private void validateNoSessionForRoutineAndDate(Long routineId, LocalDate sessionDate) {
        if (workoutSessionRepository.existsByRoutineIdAndSessionDate(routineId, sessionDate)) {
            throw new ConflictException(
                "Ya existe una sesión de entrenamiento para la rutina con id: " + routineId +
                " en la fecha: " + sessionDate
            );
        }
    }
}
```

---

## 5. Service interface

**File:** `service/WorkoutSessionService.java`

```java
public interface WorkoutSessionService {

    WorkoutSessionResponse createWorkoutSession(WorkoutSessionRequest request);

    List<WorkoutSessionResponse> getBySessionDate(LocalDate from, LocalDate to);

    WorkoutSessionResponse getById(Long id);

    // Optional vacío → el controller devuelve 204.
    // No se lanza excepción: la ausencia de resultado es un estado válido, no un error.
    Optional<WorkoutSessionResponse> getLatestWorkoutSessionByRoutineId(Long routineId);

    void delete(Long id);
}
```

---

## 6. Service implementation

**File:** `service/impl/WorkoutSessionServiceImpl.java`

```java
@Service
@AllArgsConstructor
@Transactional          // a nivel de clase: cubre todos los métodos de escritura por defecto
public class WorkoutSessionServiceImpl implements WorkoutSessionService {

    // ... dependencias inyectadas por constructor (Lombok @AllArgsConstructor) ...

    @Override
    public WorkoutSessionResponse createWorkoutSession(WorkoutSessionRequest request) {
        // 1. Validar reglas de negocio primero (lanza 409 / 422 si se violan)
        workoutSessionValidator.validateForCreate(request);

        // 2. Cargar entidades relacionadas; lanza 404 si no existen
        RoutineEntity routine = routineRepository.findById(request.routineId())
                .orElseThrow(() -> new EntityNotFoundException(
                        "No se encontró la rutina con id: " + request.routineId()));

        // 3. Mapear + asignar los campos que el mapper ignoró intencionadamente
        WorkoutSessionEntity entity = workoutSessionMapper.toEntity(request);
        entity.setRoutine(routine);
        entity.setRoutineName(routine.getName()); // foto del nombre — no confiar en el cliente

        // 4. Construir entidades hijas y enlazar relaciones bidireccionales
        addExercisesToWorkoutSession(entity, request.exercises());

        // 5. Persistir; cascade ALL propaga la operación a los hijos automáticamente
        WorkoutSessionEntity saved = workoutSessionRepository.save(entity);
        return workoutSessionMapper.toResponse(saved);
    }

    @Override
    @Transactional(readOnly = true)   // desactiva dirty-checking; habilita réplicas de lectura
    public List<WorkoutSessionResponse> getBySessionDate(LocalDate from, LocalDate to) {
        List<WorkoutSessionEntity> sessions =
                workoutSessionRepository.findBySessionDateBetweenOrderBySessionDateDesc(from, to);
        if (ListUtils.isNullOrEmpty(sessions)) {
            return List.of();
        }
        return workoutSessionMapper.toResponseList(sessions);
    }

    @Override
    @Transactional(readOnly = true)
    public WorkoutSessionResponse getById(Long id) {
        return workoutSessionRepository.findById(id)
                .map(workoutSessionMapper::toResponse)
                .orElseThrow(() -> new EntityNotFoundException(
                        "No se encontró la sesión de entrenamiento con id: " + id));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<WorkoutSessionResponse> getLatestWorkoutSessionByRoutineId(Long routineId) {
        // Optional.map transforma la entidad en response si existe, o propaga el vacío.
        // El controller mapea vacío → 204, presente → 200.
        return workoutSessionRepository.findFirstByRoutineIdOrderBySessionDateDesc(routineId)
                .map(workoutSessionMapper::toResponse);
    }

    @Override
    public void delete(Long id) {
        if (!workoutSessionRepository.existsById(id)) {
            throw new EntityNotFoundException(
                    "No se encontró la sesión de entrenamiento con id: " + id);
        }
        workoutSessionRepository.deleteById(id);
    }
}
```

---

## 7. Controller

**File:** `controller/WorkoutSessionController.java`

```java
@Tag(name = "Workout Sessions", description = "Registro de sesiones de entrenamiento completadas")
@RestController
@RequestMapping(ApiConfig.API_BASE_URL + "workout-sessions")  // nunca hardcodear el prefijo /api/...
@AllArgsConstructor
public class WorkoutSessionController {

    private final WorkoutSessionService workoutSessionService;

    @Operation(summary = "Registrar una nueva sesión de entrenamiento")
    @ApiResponse(responseCode = "201", description = "Sesión registrada correctamente")
    @ApiResponse(responseCode = "400", description = "Datos de entrada inválidos")
    @PostMapping
    public ResponseEntity<WorkoutSessionResponse> create(
            @Valid @RequestBody WorkoutSessionRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(workoutSessionService.createWorkoutSession(request));
    }

    @Operation(summary = "Listar sesiones entre dos fechas")
    @ApiResponse(responseCode = "200", description = "Lista de sesiones en el rango indicado")
    @GetMapping("/between-dates")
    public ResponseEntity<List<WorkoutSessionResponse>> findBetweenDates(
            // @DateTimeFormat garantiza que Spring parsee fechas ISO-8601 (yyyy-MM-dd).
            // Sin él, una fecha mal formada puede producir un 500 en vez del 400 esperado.
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate start,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate end) {
        return ResponseEntity.ok(workoutSessionService.getBySessionDate(start, end));
    }

    @Operation(summary = "Obtener sesión por ID")
    @ApiResponse(responseCode = "200", description = "Sesión encontrada")
    @ApiResponse(responseCode = "404", description = "Sesión no encontrada")
    @GetMapping("/{id}")
    public ResponseEntity<WorkoutSessionResponse> findById(@PathVariable Long id) {
        return ResponseEntity.ok(workoutSessionService.getById(id));
    }

    @Operation(summary = "Obtener la última sesión de una rutina",
               description = "Devuelve 204 si la rutina aún no tiene sesiones registradas")
    @ApiResponse(responseCode = "200", description = "Última sesión encontrada")
    @ApiResponse(responseCode = "204", description = "Sin historial para esta rutina")
    @GetMapping("/routines/{routineId}/latest")
    public ResponseEntity<WorkoutSessionResponse> findLatest(@PathVariable Long routineId) {
        // Optional vacío → 204 para que el frontend sepa que aún no hay historial
        return workoutSessionService.getLatestWorkoutSessionByRoutineId(routineId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.noContent().build());
    }

    @Operation(summary = "Eliminar una sesión de entrenamiento")
    @ApiResponse(responseCode = "204", description = "Sesión eliminada")
    @ApiResponse(responseCode = "404", description = "Sesión no encontrada")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteById(@PathVariable Long id) {
        workoutSessionService.delete(id);
        return ResponseEntity.noContent().build();
    }
}
```

**Sin try/catch en ningún método** — `GlobalExceptionHandler` captura todas las excepciones custom y devuelve `ErrorResponse`.

---

## 8. Tests

**File:** `test/.../service/impl/WorkoutSessionServiceImplTest.java`

```java
// @ExtendWith(MockitoExtension.class): integra Mockito con JUnit 5 sin levantar
// el contexto de Spring. Cada dependencia del servicio se reemplaza por un mock
// que podemos controlar, aislando completamente la lógica del servicio.
@ExtendWith(MockitoExtension.class)
class WorkoutSessionServiceImplTest {

    @Mock WorkoutSessionRepository workoutSessionRepository;
    @Mock RoutineRepository routineRepository;
    @Mock WorkoutSessionMapper workoutSessionMapper;
    @Mock ExerciseTemplateRepository exerciseTemplateRepository;
    @Mock LoggedSetMapper loggedSetMapper;
    @Mock WorkoutSessionValidator workoutSessionValidator;

    @InjectMocks
    WorkoutSessionServiceImpl service;

    @Test
    void should_createWorkoutSession_when_validRequest() {
        // arrange
        WorkoutSessionRequest request = buildRequest(1L, LocalDate.now());
        RoutineEntity routine = buildRoutine(1L, "Push Day");
        WorkoutSessionEntity entity = buildSessionEntity(null);
        WorkoutSessionResponse expectedResponse = buildResponse(1L, "Push Day");

        when(routineRepository.findById(1L)).thenReturn(Optional.of(routine));
        when(workoutSessionMapper.toEntity(request)).thenReturn(entity);
        when(exerciseTemplateRepository.findAllById(List.of(1L)))
                .thenReturn(List.of(buildTemplate(1L, "Press Banca")));
        when(loggedSetMapper.toEntity(any(LoggedSetRequest.class)))
                .thenReturn(LoggedSetEntity.builder().numberSet(1).build());
        when(workoutSessionRepository.save(entity)).thenReturn(entity);
        when(workoutSessionMapper.toResponse(entity)).thenReturn(expectedResponse);

        // act
        WorkoutSessionResponse result = service.createWorkoutSession(request);

        // assert
        assertThat(result).isEqualTo(expectedResponse);
        // Verificamos que el validador se invocó antes de persistir
        verify(workoutSessionValidator).validateForCreate(request);
        verify(workoutSessionRepository).save(entity);
    }

    @Test
    void should_throwConflictException_when_sessionAlreadyExistsForRoutineAndDate() {
        WorkoutSessionRequest request = buildRequest(1L, LocalDate.now());
        doThrow(new ConflictException("Ya existe una sesión para esa rutina en esa fecha"))
                .when(workoutSessionValidator).validateForCreate(request);

        assertThatThrownBy(() -> service.createWorkoutSession(request))
                .isInstanceOf(ConflictException.class);

        // Si el validador lanza, no debe llegar a consultar la BD ni a guardar nada
        verify(routineRepository, never()).findById(any());
        verify(workoutSessionRepository, never()).save(any());
    }

    @Test
    void should_throwEntityNotFoundException_when_routineNotFound() {
        WorkoutSessionRequest request = buildRequest(99L, LocalDate.now());
        when(routineRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.createWorkoutSession(request))
                .isInstanceOf(EntityNotFoundException.class)
                .hasMessageContaining("99");

        verify(workoutSessionRepository, never()).save(any());
    }

    // --- helpers ---

    private WorkoutSessionRequest buildRequest(Long routineId, LocalDate date) {
        LoggedSetRequest set = new LoggedSetRequest(1, new BigDecimal("80.00"), 8, 7);
        LoggedExerciseRequest ex = new LoggedExerciseRequest(1L, 1, null, List.of(set));
        return new WorkoutSessionRequest(date, routineId, null, List.of(ex));
    }

    // Construir la entidad con @Builder para que @Builder.Default inicialice la lista exercises.
    // Los constructores directos dejan las colecciones a null — el servicio llama a
    // getExercises().add(...) y fallaría con NPE.
    private WorkoutSessionEntity buildSessionEntity(Long id) {
        return WorkoutSessionEntity.builder().id(id).sessionDate(LocalDate.now())
                .routineName("Push Day").build();
    }

    private RoutineEntity buildRoutine(Long id, String name) {
        return RoutineEntity.builder().id(id).name(name).build();
    }

    private ExerciseTemplateEntity buildTemplate(Long id, String name) {
        return ExerciseTemplateEntity.builder().id(id).name(name).build();
    }

    private WorkoutSessionResponse buildResponse(Long id, String routineName) {
        return new WorkoutSessionResponse(id, LocalDate.now(), 1L, routineName,
                null, LocalDateTime.now(), Collections.emptyList());
    }
}
```

---

## Summary: data flow

```
POST /api/workout-service/workout-sessions
        │
        ▼
WorkoutSessionController.create(@Valid @RequestBody)
        │  GlobalExceptionHandler captura cualquier excepción → ErrorResponse
        ▼
WorkoutSessionServiceImpl.createWorkoutSession()
        ├─ WorkoutSessionValidator.validateForCreate()   → ConflictException (409)
        ├─ routineRepository.findById()                  → EntityNotFoundException (404)
        ├─ workoutSessionMapper.toEntity()
        ├─ addExercisesToWorkoutSession()                → EntityNotFoundException (404)
        ├─ workoutSessionRepository.save()               [cascade ALL → hijos]
        └─ workoutSessionMapper.toResponse()
                │
                ▼
        ResponseEntity<WorkoutSessionResponse> 201
```
