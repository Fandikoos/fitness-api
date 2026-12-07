package com.fitness.workout.controller;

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
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Borrado de un ejercicio del catálogo en uso → 409 con mensaje propio (no el genérico de la FK).
 *
 * --- Por qué integración ---
 * El validador está probado con mocks; aquí se comprueba que las consultas JPQL de conteo
 * (RoutineExerciseRepository / LoggedExerciseRepository) cuentan de verdad contra MySQL.
 * Las rutinas y sesiones se crean por la API, igual que lo haría un cliente.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class ExerciseTemplateDeleteIntegrationTest {

    private static final String TEMPLATES_URL = ApiConfig.API_BASE_URL + "exercise-templates";
    private static final String PROGRAMS_URL = ApiConfig.API_BASE_URL + "programs";
    private static final String ROUTINES_URL = ApiConfig.API_BASE_URL + "routines";
    private static final String SESSIONS_URL = ApiConfig.API_BASE_URL + "workout-sessions";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ExerciseTemplateRepository exerciseTemplateRepository;

    private UserEntity user;
    private Long templateId;

    @BeforeEach
    void setUp() {
        // Programas y sesiones necesitan un dueño real en BD (FK user_id).
        user = userRepository.save(UserEntity.builder()
                .email("user@test.com")
                .passwordHash("{noop}irrelevante")
                .displayName("user")
                .role(Role.USER)
                .build());
        templateId = exerciseTemplateRepository.save(ExerciseTemplateEntity.builder()
                .name("Press Banca")
                .muscleGroup(MuscleGroup.CHEST)
                .build()).getId();
    }

    @Test
    void should_return204_when_adminDeletesUnusedTemplate() throws Exception {
        mockMvc.perform(delete(TEMPLATES_URL + "/" + templateId).with(asAdmin()))
                .andExpect(status().isNoContent());

        assertThat(exerciseTemplateRepository.existsById(templateId)).isFalse();
    }

    @Test
    void should_return409WithRoutineCount_when_adminDeletesTemplateUsedInRoutine() throws Exception {
        Long programId = postAndGetId(PROGRAMS_URL, """
                {"name": "Programa", "active": false}
                """);
        Long routineId = createRoutineWithTemplate(programId);

        mockMvc.perform(delete(TEMPLATES_URL + "/" + templateId).with(asAdmin()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("El ejercicio se usa en 1 rutina y no se puede borrar"));

        assertThat(exerciseTemplateRepository.existsById(templateId)).isTrue();

        // Con una sesión registrada también aparece en el mensaje.
        postAndGetId(SESSIONS_URL, """
                {"sessionDate": "2026-11-02", "routineId": %d,
                 "exercises": [{"exerciseTemplateId": %d, "orderInSession": 1,
                                "sets": [{"numberSet": 1, "weightKg": 80.0, "reps": 8, "rpe": 8}]}]}
                """.formatted(routineId, templateId));

        mockMvc.perform(delete(TEMPLATES_URL + "/" + templateId).with(asAdmin()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message")
                        .value("El ejercicio se usa en 1 rutina y 1 sesión registrada y no se puede borrar"));
    }

    @Test
    void should_return404_when_adminDeletesNonExistentTemplate() throws Exception {
        mockMvc.perform(delete(TEMPLATES_URL + "/" + (templateId + 1000)).with(asAdmin()))
                .andExpect(status().isNotFound());
    }

    private Long createRoutineWithTemplate(Long programId) throws Exception {
        return postAndGetId(ROUTINES_URL, """
                {"name": "Push", "dayOfWeek": "MONDAY", "programId": %d,
                 "exercises": [{"exerciseTemplateId": %d, "orderInRoutine": 1,
                                "sets": [{"numberSet": 1, "weightKg": 80.0, "reps": 8}]}]}
                """.formatted(programId, templateId));
    }

    private Long postAndGetId(String url, String json) throws Exception {
        String response = mockMvc.perform(post(url).with(asUser())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(response, "$.id")).longValue();
    }

    // El sub es el id real: lo lee CurrentUser para asignar el dueño de programas y sesiones.
    private RequestPostProcessor asUser() {
        return jwt().jwt(j -> j.subject(user.getId().toString()))
                .authorities(new SimpleGrantedAuthority("ROLE_USER"));
    }

    // El catálogo es global: para borrar da igual quién sea el admin, solo importa el rol.
    private RequestPostProcessor asAdmin() {
        return jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }
}
