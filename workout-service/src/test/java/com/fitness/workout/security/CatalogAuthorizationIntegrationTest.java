package com.fitness.workout.security;

import com.fitness.workout.TestcontainersConfiguration;
import com.fitness.workout.config.ApiConfig;
import com.fitness.workout.entity.ExerciseTemplateEntity;
import com.fitness.workout.enums.MuscleGroup;
import com.fitness.workout.repository.ExerciseTemplateRepository;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Autorización por rol del catálogo: leer cualquiera autenticado, escribir solo ADMIN.
 *
 * --- Por qué integración ---
 * El 403 de @PreAuthorize se lanza dentro del controller y lo traduce GlobalExceptionHandler.
 * Solo con el contexto real se comprueba que sale un 403 con ErrorResponse (y no un 500).
 *
 * --- jwt().authorities(...) ---
 * Simula un token ya validado con esas authorities, sin pasar por /auth/login. Hay que darlas
 * explícitas: por defecto jwt() trae SCOPE_read, que no es ningún rol.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class CatalogAuthorizationIntegrationTest {

    private static final String TEMPLATES_URL = ApiConfig.API_BASE_URL + "exercise-templates";
    private static final String TEMPLATE_BODY = """
            {"name": "Sentadilla", "muscleGroup": "QUADRICEPS"}
            """;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ExerciseTemplateRepository exerciseTemplateRepository;

    private Long templateId;

    @BeforeEach
    void setUp() {
        templateId = exerciseTemplateRepository.save(ExerciseTemplateEntity.builder()
                .name("Press Banca")
                .muscleGroup(MuscleGroup.CHEST)
                .build()).getId();
    }

    @Test
    void should_return200_when_userReadsCatalog() throws Exception {
        mockMvc.perform(get(TEMPLATES_URL).with(asUser()))
                .andExpect(status().isOk());

        mockMvc.perform(get(TEMPLATES_URL + "/" + templateId).with(asUser()))
                .andExpect(status().isOk());
    }

    @Test
    void should_return404WithErrorResponse_when_routeDoesNotExist() throws Exception {
        mockMvc.perform(get(ApiConfig.API_BASE_URL + "no-existe").with(jwt()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.message").value("La ruta solicitada no existe"));
    }

    @Test
    void should_return403WithErrorResponse_when_userCreatesTemplate() throws Exception {
        mockMvc.perform(post(TEMPLATES_URL).with(asUser())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(TEMPLATE_BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.error").value("Forbidden"))
                .andExpect(jsonPath("$.message").value(JsonAccessDeniedHandler.FORBIDDEN_MESSAGE))
                .andExpect(jsonPath("$.path").value(TEMPLATES_URL));
    }

    @Test
    void should_return403_when_userUpdatesTemplate() throws Exception {
        mockMvc.perform(put(TEMPLATES_URL + "/" + templateId).with(asUser())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(TEMPLATE_BODY))
                .andExpect(status().isForbidden());

        // @PreAuthorize corta ANTES de entrar al método: el servicio ni se llama.
        assertThat(exerciseTemplateRepository.findById(templateId))
                .get().extracting(ExerciseTemplateEntity::getName).isEqualTo("Press Banca");
    }

    @Test
    void should_return403_when_userDeletesTemplate() throws Exception {
        mockMvc.perform(delete(TEMPLATES_URL + "/" + templateId).with(asUser()))
                .andExpect(status().isForbidden());

        assertThat(exerciseTemplateRepository.existsById(templateId)).isTrue();
    }

    @Test
    void should_return201_when_adminCreatesTemplate() throws Exception {
        mockMvc.perform(post(TEMPLATES_URL).with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(TEMPLATE_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Sentadilla"));
    }

    // Mismas authorities que produce JwtConfig a partir del claim "roles" del token real.
    private RequestPostProcessor asUser() {
        return jwt().authorities(new SimpleGrantedAuthority("ROLE_USER"));
    }

    private RequestPostProcessor asAdmin() {
        return jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }
}
