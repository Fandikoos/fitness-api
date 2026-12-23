package com.fitness.workout.security;

import com.fitness.workout.TestcontainersConfiguration;
import com.fitness.workout.config.ApiConfig;
import com.fitness.workout.entity.ExerciseTemplateEntity;
import com.fitness.workout.entity.UserEntity;
import com.fitness.workout.enums.MuscleGroup;
import com.fitness.workout.enums.Role;
import com.fitness.workout.repository.ExerciseTemplateRepository;
import com.fitness.workout.repository.UserRepository;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Tests de autorización a nivel de objeto (BOLA / IDOR, OWASP API1): el usuario B no puede
 * leer, editar ni borrar los programas, rutinas, sesiones y medidas del usuario A.
 *
 * --- Por qué integración y no unitarios ---
 * Lo que protege es el filtro por usuario DENTRO de la consulta (findByIdAndUserId...). Con
 * mocks solo comprobaríamos que se llama al método; aquí comprobamos que el SQL generado por
 * Spring Data devuelve de verdad vacío para los datos ajenos.
 *
 * --- jwt() con subject = id ---
 * No hace falta pasar por /auth/login: jwt() mete en el SecurityContext un token ya validado.
 * El sub tiene que ser el id real del usuario, que es lo que lee CurrentUser.
 *
 * --- @Transactional ---
 * Igual que en SecurityIntegrationTest: MockMvc corre en el hilo del test, así que todo lo
 * creado (usuarios, programas, sesiones) se deshace al terminar cada test.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class OwnershipIntegrationTest {

    private static final String PROGRAMS_URL = ApiConfig.API_BASE_URL + "programs";
    private static final String ROUTINES_URL = ApiConfig.API_BASE_URL + "routines";
    private static final String SESSIONS_URL = ApiConfig.API_BASE_URL + "workout-sessions";
    private static final String MEASURES_URL = ApiConfig.API_BASE_URL + "measures";
    private static final String SESSION_DATE = "2026-11-02";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ExerciseTemplateRepository exerciseTemplateRepository;

    private UserEntity userA;
    private UserEntity userB;
    private Long templateId;

    @BeforeEach
    void setUp() {
        userA = persistUser("a@test.com");
        userB = persistUser("b@test.com");
        // El catálogo es compartido (no tiene dueño): ambos usuarios pueden usar el template.
        templateId = exerciseTemplateRepository.save(ExerciseTemplateEntity.builder()
                .name("Press Banca")
                .muscleGroup(MuscleGroup.CHEST)
                .build()).getId();
    }

    // =========================================================================
    // Programas
    // =========================================================================

    @Test
    void should_return404_when_userBReadsProgramOfUserA() throws Exception {
        Long programA = createProgram(userA, "Programa A", false);

        // Happy path: el dueño sí lo ve
        mockMvc.perform(get(PROGRAMS_URL + "/" + programA).with(as(userA)))
                .andExpect(status().isOk());

        mockMvc.perform(get(PROGRAMS_URL + "/" + programA).with(as(userB)))
                .andExpect(status().isNotFound());
    }

    @Test
    void should_returnSameMessage_when_programIsForeignOrDoesNotExist() throws Exception {
        // 404 con el mismo mensaje en los dos casos: B no puede distinguir "existe pero no es
        // mío" de "no existe", así que no puede ir descubriendo ids válidos.
        Long programA = createProgram(userA, "Programa A", false);
        Long nonExistent = programA + 1000;

        mockMvc.perform(get(PROGRAMS_URL + "/" + programA).with(as(userB)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("No se encontró el programa con id: " + programA));
        mockMvc.perform(get(PROGRAMS_URL + "/" + nonExistent).with(as(userB)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("No se encontró el programa con id: " + nonExistent));
    }

    @Test
    void should_return404AndKeepProgram_when_userBUpdatesProgramOfUserA() throws Exception {
        Long programA = createProgram(userA, "Programa A", false);

        mockMvc.perform(put(PROGRAMS_URL + "/" + programA).with(as(userB))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(programJson("Hackeado", false)))
                .andExpect(status().isNotFound());

        mockMvc.perform(get(PROGRAMS_URL + "/" + programA).with(as(userA)))
                .andExpect(jsonPath("$.name").value("Programa A"));
    }

    @Test
    void should_return404AndKeepProgram_when_userBDeletesProgramOfUserA() throws Exception {
        Long programA = createProgram(userA, "Programa A", false);

        mockMvc.perform(delete(PROGRAMS_URL + "/" + programA).with(as(userB)))
                .andExpect(status().isNotFound());

        mockMvc.perform(get(PROGRAMS_URL + "/" + programA).with(as(userA)))
                .andExpect(status().isOk());
    }

    @Test
    void should_listOnlyOwnPrograms_when_listingPrograms() throws Exception {
        createProgram(userA, "Programa A", false);
        createProgram(userB, "Programa B", false);

        mockMvc.perform(get(PROGRAMS_URL).with(as(userB)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].name").value("Programa B"));
    }

    @Test
    void should_keepActiveProgramOfUserA_when_userBActivatesTheirs() throws Exception {
        // "Solo un programa activo" es por usuario: activar el de B no desactiva el de A.
        Long programA = createProgram(userA, "Programa A", true);
        Long programB = createProgram(userB, "Programa B", true);

        mockMvc.perform(get(PROGRAMS_URL + "/active").with(as(userA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(programA));
        mockMvc.perform(get(PROGRAMS_URL + "/active").with(as(userB)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(programB));
    }

    @Test
    void should_return204_when_userHasNoActiveProgramAndOtherUserDoes() throws Exception {
        createProgram(userA, "Programa A", true);

        mockMvc.perform(get(PROGRAMS_URL + "/active").with(as(userB)))
                .andExpect(status().isNoContent());
    }

    // =========================================================================
    // Rutinas
    // =========================================================================

    @Test
    void should_return404_when_userBReadsRoutineOfUserA() throws Exception {
        Long routineA = createRoutine(userA, createProgram(userA, "Programa A", false), "Push", "MONDAY");

        mockMvc.perform(get(ROUTINES_URL + "/" + routineA).with(as(userA)))
                .andExpect(status().isOk());
        mockMvc.perform(get(ROUTINES_URL + "/" + routineA).with(as(userB)))
                .andExpect(status().isNotFound());
    }

    @Test
    void should_return404_when_userBCreatesRoutineInProgramOfUserA() throws Exception {
        Long programA = createProgram(userA, "Programa A", false);

        mockMvc.perform(post(ROUTINES_URL).with(as(userB))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(routineJson("Intrusa", "MONDAY", programA)))
                .andExpect(status().isNotFound());
    }

    @Test
    void should_return404NotConflict_when_userBCreatesRoutineOnTakenDayOfProgramOfUserA() throws Exception {
        // A ya tiene rutina el lunes. Si se validara el día antes que el dueño, B recibiría un
        // 409 que le confirmaría que el programa existe (y qué días entrena A).
        Long programA = createProgram(userA, "Programa A", false);
        createRoutine(userA, programA, "Push", "MONDAY");

        mockMvc.perform(post(ROUTINES_URL).with(as(userB))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(routineJson("Intrusa", "MONDAY", programA)))
                .andExpect(status().isNotFound());
    }

    @Test
    void should_return404_when_userBUpdatesRoutineOfUserA() throws Exception {
        Long programA = createProgram(userA, "Programa A", false);
        Long routineA = createRoutine(userA, programA, "Push", "MONDAY");
        Long programB = createProgram(userB, "Programa B", false);

        mockMvc.perform(put(ROUTINES_URL + "/" + routineA).with(as(userB))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(routineJson("Robada", "MONDAY", programB)))
                .andExpect(status().isNotFound());
    }

    @Test
    void should_return404_when_userBMovesOwnRoutineToProgramOfUserA() throws Exception {
        Long programA = createProgram(userA, "Programa A", false);
        Long programB = createProgram(userB, "Programa B", false);
        Long routineB = createRoutine(userB, programB, "Pull", "TUESDAY");

        mockMvc.perform(put(ROUTINES_URL + "/" + routineB).with(as(userB))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(routineJson("Pull", "TUESDAY", programA)))
                .andExpect(status().isNotFound());
    }

    @Test
    void should_return404AndKeepRoutine_when_userBDeletesRoutineOfUserA() throws Exception {
        Long routineA = createRoutine(userA, createProgram(userA, "Programa A", false), "Push", "MONDAY");

        mockMvc.perform(delete(ROUTINES_URL + "/" + routineA).with(as(userB)))
                .andExpect(status().isNotFound());

        mockMvc.perform(get(ROUTINES_URL + "/" + routineA).with(as(userA)))
                .andExpect(status().isOk());
    }

    @Test
    void should_notReturnRoutinesOfUserA_when_userBListsRoutines() throws Exception {
        createRoutine(userA, createProgram(userA, "Programa A", false), "Push A", "MONDAY");
        createRoutine(userB, createProgram(userB, "Programa B", false), "Push B", "MONDAY");

        mockMvc.perform(get(ROUTINES_URL).with(as(userB)))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].name").value("Push B"));
        // El filtro por día también es por usuario
        mockMvc.perform(get(ROUTINES_URL).param("dayOfWeek", "MONDAY").with(as(userB)))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].name").value("Push B"));
    }

    @Test
    void should_return404_when_userBListsRoutinesOfProgramOfUserA() throws Exception {
        Long programA = createProgram(userA, "Programa A", false);
        createRoutine(userA, programA, "Push", "MONDAY");

        mockMvc.perform(get(ROUTINES_URL + "/program/" + programA).with(as(userB)))
                .andExpect(status().isNotFound());
    }

    // =========================================================================
    // Sesiones
    // =========================================================================

    @Test
    void should_return404_when_userBCreatesSessionWithRoutineOfUserA() throws Exception {
        Long routineA = createRoutine(userA, createProgram(userA, "Programa A", false), "Push", "MONDAY");

        mockMvc.perform(post(SESSIONS_URL).with(as(userB))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(sessionJson(routineA)))
                .andExpect(status().isNotFound());
    }

    @Test
    void should_return404NotConflict_when_userBCreatesSessionOnDateAlreadyLoggedByUserA() throws Exception {
        // A ya entrenó esa rutina ese día. Un 409 le diría a B que la rutina existe y cuándo entrena A.
        Long routineA = createRoutine(userA, createProgram(userA, "Programa A", false), "Push", "MONDAY");
        createSession(userA, routineA);

        mockMvc.perform(post(SESSIONS_URL).with(as(userB))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(sessionJson(routineA)))
                .andExpect(status().isNotFound());
    }

    @Test
    void should_return404_when_userBReadsSessionOfUserA() throws Exception {
        Long sessionA = createSession(userA,
                createRoutine(userA, createProgram(userA, "Programa A", false), "Push", "MONDAY"));

        mockMvc.perform(get(SESSIONS_URL + "/" + sessionA).with(as(userA)))
                .andExpect(status().isOk());
        mockMvc.perform(get(SESSIONS_URL + "/" + sessionA).with(as(userB)))
                .andExpect(status().isNotFound());
    }

    @Test
    void should_return404AndKeepSession_when_userBDeletesSessionOfUserA() throws Exception {
        Long sessionA = createSession(userA,
                createRoutine(userA, createProgram(userA, "Programa A", false), "Push", "MONDAY"));

        mockMvc.perform(delete(SESSIONS_URL + "/" + sessionA).with(as(userB)))
                .andExpect(status().isNotFound());

        mockMvc.perform(get(SESSIONS_URL + "/" + sessionA).with(as(userA)))
                .andExpect(status().isOk());
    }

    @Test
    void should_notReturnSessionsOfUserA_when_userBListsSessionsBetweenDates() throws Exception {
        createSession(userA, createRoutine(userA, createProgram(userA, "Programa A", false), "Push", "MONDAY"));

        mockMvc.perform(get(SESSIONS_URL + "/between-dates").with(as(userA))
                        .param("start", "2026-11-01").param("end", "2026-11-30"))
                .andExpect(jsonPath("$", hasSize(1)));
        mockMvc.perform(get(SESSIONS_URL + "/between-dates").with(as(userB))
                        .param("start", "2026-11-01").param("end", "2026-11-30"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void should_return204_when_userBAsksLatestSessionOfRoutineOfUserA() throws Exception {
        // 204 = "sin historial", lo mismo que vería con una rutina suya sin sesiones: no revela nada.
        Long routineA = createRoutine(userA, createProgram(userA, "Programa A", false), "Push", "MONDAY");
        createSession(userA, routineA);

        mockMvc.perform(get(SESSIONS_URL + "/routines/" + routineA + "/latest").with(as(userA)))
                .andExpect(status().isOk());
        mockMvc.perform(get(SESSIONS_URL + "/routines/" + routineA + "/latest").with(as(userB)))
                .andExpect(status().isNoContent());
    }

    // =========================================================================
    // Medidas corporales
    // =========================================================================

    @Test
    void should_notReturnMeasuresOfUserA_when_userBListsMeasures() throws Exception {
        createMeasure(userA);

        assertMeasureOfUserAIsIntact();
        mockMvc.perform(get(MEASURES_URL).with(as(userB))
                        .param("from", "2026-11-01").param("to", "2026-11-30"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void should_return404AndKeepMeasure_when_userBUpdatesMeasureOfUserA() throws Exception {
        Long measureA = createMeasure(userA);

        mockMvc.perform(put(MEASURES_URL + "/" + measureA).with(as(userB))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"weightKg\": 120}"))
                .andExpect(status().isNotFound());

        assertMeasureOfUserAIsIntact();
    }

    @Test
    void should_return404NotUnprocessable_when_userBSendsEmptyUpdateToMeasureOfUserA() throws Exception {
        // Un 422 le confirmaría a B que la medida existe: el dueño se comprueba antes que la regla de negocio.
        Long measureA = createMeasure(userA);

        mockMvc.perform(put(MEASURES_URL + "/" + measureA).with(as(userB))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void should_return404AndKeepMeasure_when_userBDeletesMeasureOfUserA() throws Exception {
        Long measureA = createMeasure(userA);

        mockMvc.perform(delete(MEASURES_URL + "/" + measureA).with(as(userB)))
                .andExpect(status().isNotFound());

        assertMeasureOfUserAIsIntact();
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private UserEntity persistUser(String email) {
        return userRepository.save(UserEntity.builder()
                .email(email)
                .passwordHash("{noop}irrelevante")
                .displayName(email)
                .role(Role.USER)
                .build());
    }

    // Petición "como" ese usuario: un JWT ya validado cuyo sub es su id.
    private RequestPostProcessor as(UserEntity user) {
        return jwt().jwt(j -> j.subject(user.getId().toString()));
    }

    private Long createProgram(UserEntity owner, String name, boolean active) throws Exception {
        return postAndGetId(owner, PROGRAMS_URL, programJson(name, active));
    }

    private Long createRoutine(UserEntity owner, Long programId, String name, String day) throws Exception {
        return postAndGetId(owner, ROUTINES_URL, routineJson(name, day, programId));
    }

    private Long createSession(UserEntity owner, Long routineId) throws Exception {
        return postAndGetId(owner, SESSIONS_URL, sessionJson(routineId));
    }

    private Long createMeasure(UserEntity owner) throws Exception {
        return postAndGetId(owner, MEASURES_URL, """
                {"weightKg": 75.5, "measuredAt": "2026-11-02T08:00:00"}
                """);
    }

    // No hay GET /measures/{id}: se comprueba con el listado por fechas del propio A.
    private void assertMeasureOfUserAIsIntact() throws Exception {
        mockMvc.perform(get(MEASURES_URL).with(as(userA))
                        .param("from", "2026-11-01").param("to", "2026-11-30"))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].weightKg").value(75.5));
    }

    private Long postAndGetId(UserEntity owner, String url, String json) throws Exception {
        String response = mockMvc.perform(post(url).with(as(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(response, "$.id")).longValue();
    }

    private String programJson(String name, boolean active) {
        return """
                {"name": "%s", "active": %b}
                """.formatted(name, active);
    }

    private String routineJson(String name, String day, Long programId) {
        return """
                {"name": "%s", "dayOfWeek": "%s", "programId": %d}
                """.formatted(name, day, programId);
    }

    private String sessionJson(Long routineId) {
        return """
                {"sessionDate": "%s", "routineId": %d,
                 "exercises": [{"exerciseTemplateId": %d, "orderInSession": 1,
                                "sets": [{"numberSet": 1, "weightKg": 80.0, "reps": 8, "rpe": 8}]}]}
                """.formatted(SESSION_DATE, routineId, templateId);
    }
}
