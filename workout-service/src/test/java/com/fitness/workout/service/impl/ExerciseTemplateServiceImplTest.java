package com.fitness.workout.service.impl;

import com.fitness.workout.dto.ExerciseTemplateRequest;
import com.fitness.workout.dto.ExerciseTemplateResponse;
import com.fitness.workout.entity.ExerciseTemplateEntity;
import com.fitness.workout.enums.MuscleGroup;
import com.fitness.workout.exception.ConflictException;
import com.fitness.workout.exception.EntityNotFoundException;
import com.fitness.workout.mapper.ExerciseTemplateMapper;
import com.fitness.workout.repository.ExerciseTemplateRepository;
import com.fitness.workout.validation.ExerciseTemplateValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import com.fitness.workout.dto.PageResponse;
import org.mockito.ArgumentMatchers;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ExerciseTemplateServiceImplTest {

    @Mock
    private ExerciseTemplateRepository exerciseTemplateRepository;

    @Mock
    private ExerciseTemplateMapper exerciseTemplateMapper;

    @Mock
    private ExerciseTemplateValidator exerciseTemplateValidator;

    @InjectMocks
    private ExerciseTemplateServiceImpl exerciseTemplateService;

    // --- create ---

    @Test
    void should_createTemplate_when_validRequest() {
        ExerciseTemplateRequest request = new ExerciseTemplateRequest("Press Banca", MuscleGroup.CHEST, null, null);
        ExerciseTemplateEntity entity = buildEntity(1L, "Press Banca", MuscleGroup.CHEST);
        ExerciseTemplateResponse expectedResponse = buildResponse(1L, "Press Banca", MuscleGroup.CHEST);

        when(exerciseTemplateMapper.toEntity(request)).thenReturn(entity);
        when(exerciseTemplateRepository.save(entity)).thenReturn(entity);
        when(exerciseTemplateMapper.toResponse(entity)).thenReturn(expectedResponse);

        ExerciseTemplateResponse result = exerciseTemplateService.create(request);

        assertThat(result.name()).isEqualTo("Press Banca");
        assertThat(result.muscleGroup()).isEqualTo(MuscleGroup.CHEST);
        verify(exerciseTemplateRepository).save(entity);
    }

    // --- findById ---

    @Test
    void should_returnTemplate_when_idExists() {
        ExerciseTemplateEntity entity = buildEntity(1L, "Press Banca", MuscleGroup.CHEST);
        ExerciseTemplateResponse expectedResponse = buildResponse(1L, "Press Banca", MuscleGroup.CHEST);

        when(exerciseTemplateRepository.findById(1L)).thenReturn(Optional.of(entity));
        when(exerciseTemplateMapper.toResponse(entity)).thenReturn(expectedResponse);

        ExerciseTemplateResponse result = exerciseTemplateService.findById(1L);

        assertThat(result.name()).isEqualTo("Press Banca");
    }

    @Test
    void should_throwException_when_templateNotFound() {
        when(exerciseTemplateRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> exerciseTemplateService.findById(99L))
                .isInstanceOf(EntityNotFoundException.class)
                .hasMessageContaining("99");
    }

    // --- findAll ---

    @Test
    void should_returnAllTemplates_when_templatesExist() {
        ExerciseTemplateEntity entity1 = buildEntity(1L, "Press Banca", MuscleGroup.CHEST);
        ExerciseTemplateEntity entity2 = buildEntity(2L, "Dominadas", MuscleGroup.BACK);
        ExerciseTemplateResponse response1 = buildResponse(1L, "Press Banca", MuscleGroup.CHEST);
        ExerciseTemplateResponse response2 = buildResponse(2L, "Dominadas", MuscleGroup.BACK);

        when(exerciseTemplateRepository.findAll()).thenReturn(List.of(entity1, entity2));
        when(exerciseTemplateMapper.toResponse(entity1)).thenReturn(response1);
        when(exerciseTemplateMapper.toResponse(entity2)).thenReturn(response2);

        List<ExerciseTemplateResponse> result = exerciseTemplateService.findAll();

        assertThat(result).hasSize(2);
    }

    // --- findByNameAndMuscleGroup ---
    // Con mocks solo probamos lo que hace el servicio (delegar, mapear, montar el PageResponse).
    // Que la Specification filtre bien (mayúsculas, combinaciones) necesita una BD real: test de repositorio.

    @Test
    void should_returnMappedPage_when_templatesMatchFilters() {
        Pageable pageable = PageRequest.of(0, 2);
        ExerciseTemplateEntity entity1 = buildEntity(1L, "Press Banca", MuscleGroup.CHEST);
        ExerciseTemplateEntity entity2 = buildEntity(2L, "Press Inclinado", MuscleGroup.CHEST);
        ExerciseTemplateResponse response1 = buildResponse(1L, "Press Banca", MuscleGroup.CHEST);
        ExerciseTemplateResponse response2 = buildResponse(2L, "Press Inclinado", MuscleGroup.CHEST);

        // 5 resultados en total con páginas de 2 → 3 páginas; devolvemos la primera
        when(exerciseTemplateRepository.findAll(ArgumentMatchers.<Specification<ExerciseTemplateEntity>>any(), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(entity1, entity2), pageable, 5));
        when(exerciseTemplateMapper.toResponse(entity1)).thenReturn(response1);
        when(exerciseTemplateMapper.toResponse(entity2)).thenReturn(response2);

        PageResponse<ExerciseTemplateResponse> result =
                exerciseTemplateService.findByNameAndMuscleGroup("press", MuscleGroup.CHEST, pageable);

        assertThat(result.content()).containsExactly(response1, response2);
        assertThat(result.page()).isZero();
        assertThat(result.size()).isEqualTo(2);
        assertThat(result.totalElements()).isEqualTo(5);
        assertThat(result.totalPages()).isEqualTo(3);
        assertThat(result.first()).isTrue();
        assertThat(result.last()).isFalse();
    }

    @Test
    void should_returnEmptyPage_when_noTemplatesMatch() {
        Pageable pageable = PageRequest.of(0, 20);
        when(exerciseTemplateRepository.findAll(ArgumentMatchers.<Specification<ExerciseTemplateEntity>>any(), eq(pageable)))
                .thenReturn(Page.empty(pageable));

        PageResponse<ExerciseTemplateResponse> result =
                exerciseTemplateService.findByNameAndMuscleGroup("inexistente", MuscleGroup.BACK, pageable);

        assertThat(result.content()).isEmpty();
        assertThat(result.totalElements()).isZero();
        verifyNoInteractions(exerciseTemplateMapper);
    }

    @Test
    void should_searchWithoutFilters_when_nameAndMuscleGroupAreNull() {
        // Regresión: antes el servicio lanzaba BusinessValidationException si muscleGroup era null
        Pageable pageable = PageRequest.of(0, 20);
        when(exerciseTemplateRepository.findAll(ArgumentMatchers.<Specification<ExerciseTemplateEntity>>any(), eq(pageable)))
                .thenReturn(Page.empty(pageable));

        exerciseTemplateService.findByNameAndMuscleGroup(null, null, pageable);

        verify(exerciseTemplateRepository).findAll(ArgumentMatchers.<Specification<ExerciseTemplateEntity>>any(), eq(pageable));
    }

    // --- update ---

    @Test
    void should_updateTemplate_when_idExists() {
        ExerciseTemplateEntity entity = buildEntity(1L, "Press Banca", MuscleGroup.CHEST);
        ExerciseTemplateRequest request = new ExerciseTemplateRequest("Press Inclinado", MuscleGroup.CHEST, "img.png", null);
        ExerciseTemplateResponse expectedResponse = new ExerciseTemplateResponse(1L, "Press Inclinado", MuscleGroup.CHEST, "img.png", null);

        when(exerciseTemplateRepository.findById(1L)).thenReturn(Optional.of(entity));
        when(exerciseTemplateMapper.toResponse(entity)).thenReturn(expectedResponse);

        ExerciseTemplateResponse result = exerciseTemplateService.update(1L, request);

        assertThat(result.name()).isEqualTo("Press Inclinado");
        verify(exerciseTemplateRepository, never()).save(any());
    }

    @Test
    void should_throwException_when_updatingNonExistentTemplate() {
        ExerciseTemplateRequest request = new ExerciseTemplateRequest("Press Banca", MuscleGroup.CHEST, null, null);

        when(exerciseTemplateRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> exerciseTemplateService.update(99L, request))
                .isInstanceOf(EntityNotFoundException.class)
                .hasMessageContaining("99");
    }

    // --- delete ---

    @Test
    void should_deleteTemplate_when_idExists() {
        when(exerciseTemplateRepository.existsById(1L)).thenReturn(true);

        exerciseTemplateService.delete(1L);

        verify(exerciseTemplateValidator).validateForDelete(1L);
        verify(exerciseTemplateRepository).deleteById(1L);
    }

    @Test
    void should_throwException_when_deletingNonExistentTemplate() {
        when(exerciseTemplateRepository.existsById(99L)).thenReturn(false);

        assertThatThrownBy(() -> exerciseTemplateService.delete(99L))
                .isInstanceOf(EntityNotFoundException.class)
                .hasMessageContaining("99");

        verify(exerciseTemplateRepository, never()).deleteById(any());
        // El 404 va antes que la regla de negocio: ni se cuentan usos.
        verifyNoInteractions(exerciseTemplateValidator);
    }

    @Test
    void should_throwConflictException_when_deletingTemplateInUse() {
        when(exerciseTemplateRepository.existsById(1L)).thenReturn(true);
        doThrow(new ConflictException("El ejercicio se usa en 2 rutinas y no se puede borrar"))
                .when(exerciseTemplateValidator).validateForDelete(1L);

        assertThatThrownBy(() -> exerciseTemplateService.delete(1L))
                .isInstanceOf(ConflictException.class);

        verify(exerciseTemplateRepository, never()).deleteById(any());
    }

    // --- helpers ---

    private ExerciseTemplateEntity buildEntity(Long id, String name, MuscleGroup muscleGroup) {
        return ExerciseTemplateEntity.builder()
                .id(id)
                .name(name)
                .muscleGroup(muscleGroup)
                .build();
    }

    private ExerciseTemplateResponse buildResponse(Long id, String name, MuscleGroup muscleGroup) {
        return new ExerciseTemplateResponse(id, name, muscleGroup, null, null);
    }
}
