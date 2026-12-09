# Referencia: WorkoutSession — recorrido completo de punta a punta

Este documento sigue una funcionalidad completa, registrar una sesión de entrenamiento, a través de todas las capas del proyecto. Úsalo como plantilla concreta cuando el checklist de `SKILL.md` necesite más detalle.

---

## 1. DTO de request

**Fichero:** `dto/WorkoutSessionRequest.java`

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

Puntos clave:
- Record Java plano: sin Lombok, sin referencias JPA.
- `@Valid` en la lista anidada es obligatorio: sin él, las anotaciones dentro de `LoggedExerciseRequest` se ignoran sin avisar.
- No hay `userId`: el dueño sale del JWT, nunca del request.

---

## 2. DTO de response

**Fichero:** `dto/WorkoutSessionResponse.java`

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

**Fichero:** `mapper/WorkoutSessionMapper.java`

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
    // routineName es la "foto" copiada de routine.getName() en el servicio:
    // no se confía en que el cliente lo envíe correctamente
    @Mapping(target = "routineName", ignore = true)
    // exercises se construyen en el servicio: cada uno necesita su ExerciseTemplateEntity
    // de la BD y debe enlazarse con la sesión. @Builder.Default deja la lista
    // inicializada (vacía) en vez de null.
    @Mapping(target = "exercises", ignore = true)
    // user: el dueño lo pone el servicio a partir del JWT, nunca viene del request
    @Mapping(target = "user", ignore = true)
    WorkoutSessionEntity toEntity(WorkoutSessionRequest request);

    // MapStruct reutiliza toResponse() internamente para mapear cada elemento de la lista.
    List<WorkoutSessionResponse> toResponseList(List<WorkoutSessionEntity> entities);
}
```

---

## 4. Validador

**Fichero:** `validation/WorkoutSessionValidator.java`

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

## 5. Interfaz del servicio

**Fichero:** `service/WorkoutSessionService.java`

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

## 6. Implementación del servicio

**Fichero:** `service/impl/WorkoutSessionServiceImpl.java`

```java
@Service
@AllArgsConstructor
@Transactional          // a nivel de clase: cubre todos los métodos de escritura por defecto
public class WorkoutSessionServiceImpl implements WorkoutSessionService {

    // ... dependencias inyectadas por constructor (Lombok @AllArgsConstructor),
    //     entre ellas UserRepository y CurrentUser ...

    @Override
    public WorkoutSessionResponse createWorkoutSession(WorkoutSessionRequest request) {
        Long userId = currentUser.idUser();

        // 1. Primero el dueño (404) y luego la regla de negocio (409): al revés, un 409 sobre la
        //    rutina de otro usuario le confirmaría que existe y que entrenó ese día.
        RoutineEntity routine = routineRepository.findByIdAndProgramUserId(request.routineId(), userId)
                .orElseThrow(() -> new EntityNotFoundException(
                        "No se encontró la rutina con id: " + request.routineId()));

        // 2. Reglas de negocio (lanza 409 / 422 si se violan)
        workoutSessionValidator.validateForCreate(request);

        // 3. Mapear + asignar los campos que el mapper ignoró a propósito
        WorkoutSessionEntity entity = workoutSessionMapper.toEntity(request);
        // El dueño sale del JWT. getReferenceById: proxy sin SELECT, para la FK basta el id.
        entity.setUser(userRepository.getReferenceById(userId));
        entity.setRoutine(routine);
        entity.setRoutineName(routine.getName()); // foto del nombre — no confiar en el cliente

        // 4. Construir las entidades hijas y enlazar las relaciones bidireccionales
        addExercisesToWorkoutSession(entity, request.exercises());

        // 5. Persistir; cascade ALL propaga la operación a los hijos automáticamente
        WorkoutSessionEntity saved = workoutSessionRepository.save(entity);
        return workoutSessionMapper.toResponse(saved);
    }

    @Override
    @Transactional(readOnly = true)   // desactiva el dirty checking; habilita réplicas de lectura
    public List<WorkoutSessionResponse> getBySessionDate(LocalDate from, LocalDate to) {
        List<WorkoutSessionEntity> sessions = workoutSessionRepository
                .findByUserIdAndSessionDateBetweenOrderBySessionDateDesc(currentUser.idUser(), from, to);
        if (ListUtils.isNullOrEmpty(sessions)) {
            return List.of();
        }
        return workoutSessionMapper.toResponseList(sessions);
    }

    @Override
    @Transactional(readOnly = true)
    public WorkoutSessionResponse getById(Long id) {
        // Vacío tanto si no existe como si es de otro usuario → mismo 404, no revela nada.
        return workoutSessionRepository.findByIdAndUserId(id, currentUser.idUser())
                .map(workoutSessionMapper::toResponse)
                .orElseThrow(() -> new EntityNotFoundException(
                        "No se encontró la sesión de entrenamiento con id: " + id));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<WorkoutSessionResponse> getLatestWorkoutSessionByRoutineId(Long routineId) {
        // Optional.map transforma la entidad en response si existe, o propaga el vacío.
        // El controller mapea vacío → 204, presente → 200.
        // Con la rutina de otro usuario también sale vacío (204), igual que con una sin sesiones.
        return workoutSessionRepository
                .findFirstByUserIdAndRoutineIdOrderBySessionDateDesc(currentUser.idUser(), routineId)
                .map(workoutSessionMapper::toResponse);
    }

    @Override
    public void delete(Long id) {
        if (!workoutSessionRepository.existsByIdAndUserId(id, currentUser.idUser())) {
            throw new EntityNotFoundException(
                    "No se encontró la sesión de entrenamiento con id: " + id);
        }
        workoutSessionRepository.deleteById(id);
    }
}
```

Puntos clave:
- **Nunca** `findById` / `existsById` sobre datos con dueño: la consulta filtra por usuario (`findByIdAndUserId`, `findByIdAndProgramUserId`).
- El `routineId` del request también se carga con filtro de dueño, y **antes** del validador.
- El `deleteById` final es seguro porque `existsByIdAndUserId` ya ha comprobado el dueño en la línea anterior.

---

## 7. Controller

**Fichero:** `controller/WorkoutSessionController.java`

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
    @ApiResponse(responseCode = "404", description = "Rutina o ejercicio del catálogo no encontrados (o rutina de otro usuario)")
    @ApiResponse(responseCode = "409", description = "Ya existe una sesión para esa rutina en esa fecha")
    @PostMapping
    public ResponseEntity<WorkoutSessionResponse> create(
            @Valid @RequestBody WorkoutSessionRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(workoutSessionService.createWorkoutSession(request));
    }

    @Operation(summary = "Listar sesiones entre dos fechas")
    @ApiResponse(responseCode = "200", description = "Sesiones del usuario en el rango de fechas indicado")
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
    @ApiResponse(responseCode = "404", description = "Sesión no encontrada o de otro usuario")
    @GetMapping("/{id}")
    public ResponseEntity<WorkoutSessionResponse> findById(@PathVariable Long id) {
        return ResponseEntity.ok(workoutSessionService.getById(id));
    }

    @Operation(summary = "Obtener la última sesión de una rutina",
               description = "Devuelve 204 si la rutina aún no tiene sesiones registradas")
    @ApiResponse(responseCode = "200", description = "Última sesión encontrada")
    @ApiResponse(responseCode = "204", description = "Sin historial para esta rutina (o rutina de otro usuario)")
    @GetMapping("/routines/{routineId}/latest")
    public ResponseEntity<WorkoutSessionResponse> findLatest(@PathVariable Long routineId) {
        // Optional vacío → 204 para que el frontend sepa que aún no hay historial
        return workoutSessionService.getLatestWorkoutSessionByRoutineId(routineId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.noContent().build());
    }

    @Operation(summary = "Eliminar una sesión de entrenamiento")
    @ApiResponse(responseCode = "204", description = "Sesión eliminada")
    @ApiResponse(responseCode = "404", description = "Sesión no encontrada o de otro usuario")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteById(@PathVariable Long id) {
        workoutSessionService.delete(id);
        return ResponseEntity.noContent().build();
    }
}
```

**Sin try/catch en ningún método**: `GlobalExceptionHandler` captura todas las excepciones custom y devuelve `ErrorResponse`.
**Sin `@PreAuthorize`**: son datos con dueño, el control es el filtro de la consulta (ver `SKILL.md § 5.1`).

---

## 8. Tests

**Fichero:** `test/.../service/impl/WorkoutSessionServiceImplTest.java`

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
    @Mock UserRepository userRepository;
    // Se mockea: el test no necesita un SecurityContext real, solo "quién soy".
    @Mock CurrentUser currentUser;

    @InjectMocks
    WorkoutSessionServiceImpl service;

    private static final Long USER_ID = 1L;

    // lenient: Mockito estricto fallaría por "stubbing innecesario" en tests que no lo usan.
    @BeforeEach
    void setUp() {
        lenient().when(currentUser.idUser()).thenReturn(USER_ID);
    }

    @Test
    void should_createWorkoutSession_when_validRequest() {
        // arrange
        WorkoutSessionRequest request = buildRequest(1L, LocalDate.now());
        RoutineEntity routine = buildRoutine(1L, "Push Day");
        WorkoutSessionEntity entity = buildSessionEntity(null);
        WorkoutSessionResponse expectedResponse = buildResponse(1L, "Push Day");
        UserEntity owner = UserEntity.builder().id(USER_ID).build();

        when(routineRepository.findByIdAndProgramUserId(1L, USER_ID)).thenReturn(Optional.of(routine));
        when(userRepository.getReferenceById(USER_ID)).thenReturn(owner);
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
        // El dueño de la sesión es el usuario del token
        assertThat(entity.getUser()).isSameAs(owner);
        verify(workoutSessionValidator).validateForCreate(request);
        verify(workoutSessionRepository).save(entity);
    }

    @Test
    void should_throwConflictException_when_sessionAlreadyExistsForRoutineAndDate() {
        WorkoutSessionRequest request = buildRequest(1L, LocalDate.now());
        // La rutina es del usuario (si no, saldría 404 antes de llegar al validador)
        when(routineRepository.findByIdAndProgramUserId(1L, USER_ID))
                .thenReturn(Optional.of(buildRoutine(1L, "Push Day")));
        doThrow(new ConflictException("Ya existe una sesión para esa rutina en esa fecha"))
                .when(workoutSessionValidator).validateForCreate(request);

        assertThatThrownBy(() -> service.createWorkoutSession(request))
                .isInstanceOf(ConflictException.class);

        // Si el validador lanza, no se guarda nada
        verify(workoutSessionRepository, never()).save(any());
    }

    @Test
    void should_throwEntityNotFoundException_when_routineNotFoundOnCreate() {
        WorkoutSessionRequest request = buildRequest(99L, LocalDate.now());
        // Vacío = no existe o es de otro usuario: en ambos casos 404
        when(routineRepository.findByIdAndProgramUserId(99L, USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.createWorkoutSession(request))
                .isInstanceOf(EntityNotFoundException.class)
                .hasMessageContaining("99");

        // El 404 va antes que la regla de negocio: no se llega a validar ni a guardar
        verify(workoutSessionValidator, never()).validateForCreate(any());
        verify(workoutSessionRepository, never()).save(any());
    }

    // --- helpers ---

    private WorkoutSessionRequest buildRequest(Long routineId, LocalDate date) {
        LoggedSetRequest set = new LoggedSetRequest(1, new BigDecimal("80.00"), 8, 7);
        LoggedExerciseRequest ex = new LoggedExerciseRequest(1L, 1, null, List.of(set));
        return new WorkoutSessionRequest(date, routineId, null, List.of(ex));
    }

    // Construir la entidad con @Builder para que @Builder.Default inicialice la lista exercises.
    // Los constructores directos dejan las colecciones a null: el servicio llama a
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

Los tests unitarios no detectan una consulta equivocada (el repositorio está mockeado). La propiedad de los datos se prueba además en `security/OwnershipIntegrationTest` (usuarios A y B, Testcontainers), ej. `should_return404_when_userBCreatesSessionWithRoutineOfUserA`.

---

## Resumen: flujo de datos

```
POST /api/workout-service/workout-sessions   (Authorization: Bearer <jwt>)
        │
        ▼
SecurityFilterChain: valida el JWT → 401 si falta o es inválido
        │
        ▼
WorkoutSessionController.create(@Valid @RequestBody)   → 400 si falla Bean Validation
        │  GlobalExceptionHandler captura cualquier excepción → ErrorResponse
        ▼
WorkoutSessionServiceImpl.createWorkoutSession()
        ├─ currentUser.idUser()                               (sub del JWT)
        ├─ routineRepository.findByIdAndProgramUserId()       → EntityNotFoundException (404)
        ├─ WorkoutSessionValidator.validateForCreate()        → ConflictException (409)
        ├─ workoutSessionMapper.toEntity() + setUser(dueño del JWT)
        ├─ addExercisesToWorkoutSession()                     → EntityNotFoundException (404)
        ├─ workoutSessionRepository.save()                    [cascade ALL → hijos]
        └─ workoutSessionMapper.toResponse()
                │
                ▼
        ResponseEntity<WorkoutSessionResponse> 201
```
