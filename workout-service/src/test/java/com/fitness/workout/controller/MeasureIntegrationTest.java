package com.fitness.workout.controller;

import com.fitness.workout.TestcontainersConfiguration;
import com.fitness.workout.config.ApiConfig;
import com.fitness.workout.entity.MeasureEntity;
import com.fitness.workout.entity.UserEntity;
import com.fitness.workout.enums.Role;
import com.fitness.workout.repository.MeasureRepository;
import com.fitness.workout.repository.UserRepository;
import jakarta.persistence.EntityManager;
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

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Endpoints de medidas de punta a punta con MySQL real. El acceso a medidas de otro usuario
 * se prueba en OwnershipIntegrationTest.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class MeasureIntegrationTest {

    private static final String MEASURES_URL = ApiConfig.API_BASE_URL + "measures";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private MeasureRepository measureRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private EntityManager entityManager;

    private UserEntity user;

    @BeforeEach
    void setUp() {
        user = userRepository.save(UserEntity.builder()
                .email("measures@test.com").passwordHash("{noop}x").displayName("Test").role(Role.USER).build());
    }

    @Test
    void should_createMeasureWithCurrentDate_when_dateIsMissing() throws Exception {
        mockMvc.perform(post(MEASURES_URL).with(asUser())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"weightKg\": 75.5}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id", notNullValue()))
                .andExpect(jsonPath("$.weightKg").value(75.5))
                .andExpect(jsonPath("$.waistCm", nullValue()))
                .andExpect(jsonPath("$.measuredAt", notNullValue()));
    }

    @Test
    void should_return422_when_noMeasureIsInformed() throws Exception {
        mockMvc.perform(post(MEASURES_URL).with(asUser())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().is(422));
    }

    @Test
    void should_return400_when_measureIsOutOfRangeOrDateIsFuture() throws Exception {
        mockMvc.perform(post(MEASURES_URL).with(asUser())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"weightKg\": 755}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post(MEASURES_URL).with(asUser())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"weightKg\": 75, \"measuredAt\": \"2999-01-01T10:00:00\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void should_return400_when_measuredAtHasTimeZone() throws Exception {
        // "Z" es lo que genera toISOString() en JavaScript; "+01:00", una fecha con desfase explícito
        for (String date : List.of("2026-11-01T10:00:00.000Z", "2026-11-01T10:00:00+01:00")) {
            mockMvc.perform(post(MEASURES_URL).with(asUser())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"weightKg\": 75, \"measuredAt\": \"%s\"}".formatted(date)))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test
    void should_createMeasureWithGivenDate_when_measuredAtHasNoTimeZone() throws Exception {
        mockMvc.perform(post(MEASURES_URL).with(asUser())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"weightKg\": 75, \"measuredAt\": \"2026-11-01T10:00:00\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.measuredAt").value("2026-11-01T10:00:00"));
    }

    @Test
    void should_return422_when_rangeIsInvertedOrExtreme() throws Exception {
        mockMvc.perform(get(MEASURES_URL).with(asUser()).param("from", "2026-11-30").param("to", "2026-11-01"))
                .andExpect(status().is(422));
        // Sin límites, sumar un día a estas fechas daba un 500 o se salía del DATETIME de MySQL
        for (String to : List.of("9999-12-31", "+999999999-12-31")) {
            mockMvc.perform(get(MEASURES_URL).with(asUser()).param("from", "2026-11-01").param("to", to))
                    .andExpect(status().is(422));
        }
    }

    @Test
    void should_returnMeasuresFromOldestToNewest_when_searchingByRange() throws Exception {
        saveMeasure("74", LocalDateTime.of(2026, 11, 30, 23, 59, 59));
        saveMeasure("76", LocalDateTime.of(2026, 11, 1, 0, 0));
        saveMeasure("80", LocalDateTime.of(2026, 12, 1, 0, 0));

        mockMvc.perform(get(MEASURES_URL).with(asUser()).param("from", "2026-11-01").param("to", "2026-11-30"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].weightKg", contains(76.0, 74.0)));
    }

    @Test
    void should_return400WithParameterName_when_dateParameterIsMissing() throws Exception {
        // Lo resuelve GlobalExceptionHandler: sin su handler, esto era un 500
        mockMvc.perform(get(MEASURES_URL).with(asUser()).param("from", "2026-11-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Falta el parámetro obligatorio 'to'"));
    }

    @Test
    void should_persistChangesWithoutSave_when_updatingMeasure() throws Exception {
        LocalDateTime originalDate = LocalDateTime.of(2026, 11, 1, 8, 0);
        Long id = saveMeasure("75", originalDate).getId();

        mockMvc.perform(put(MEASURES_URL + "/" + id).with(asUser())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"waistCm\": 82}"))
                .andExpect(status().isOk());

        // El test comparte transacción con el servicio y nunca hace commit: flush() fuerza el UPDATE
        // del dirty checking y clear() obliga a releer de MySQL (docs/hibernate-jpa.md, "Dirty checking").
        entityManager.flush();
        entityManager.clear();
        MeasureEntity updated = measureRepository.findById(id).orElseThrow();
        assertThat(updated.getWaistCm()).isEqualByComparingTo("82");
        assertThat(updated.getWeightKg()).isNull();
        assertThat(updated.getMeasuredAt()).isEqualTo(originalDate);
    }

    @Test
    void should_deleteMeasure_when_itBelongsToUser() throws Exception {
        Long id = saveMeasure("75", LocalDateTime.of(2026, 11, 1, 8, 0)).getId();

        mockMvc.perform(delete(MEASURES_URL + "/" + id).with(asUser())).andExpect(status().isNoContent());

        assertThat(measureRepository.findById(id)).isEmpty();
    }

    private RequestPostProcessor asUser() {
        return jwt().jwt(j -> j.subject(user.getId().toString()));
    }

    // saveAndFlush + detach: el servicio carga la medida desde la BD, como en una petición real.
    private MeasureEntity saveMeasure(String weightKg, LocalDateTime measuredAt) {
        MeasureEntity saved = measureRepository.saveAndFlush(MeasureEntity.builder()
                .user(user).weightKg(new BigDecimal(weightKg)).measuredAt(measuredAt).build());
        entityManager.detach(saved);
        return saved;
    }
}
