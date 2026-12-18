package com.fitness.workout.service.impl;

import com.fitness.workout.dto.ExerciseTemplateRequest;
import com.fitness.workout.dto.ExerciseTemplateResponse;
import com.fitness.workout.dto.PageResponse;
import com.fitness.workout.entity.ExerciseTemplateEntity;
import com.fitness.workout.enums.MuscleGroup;
import com.fitness.workout.exception.EntityNotFoundException;
import com.fitness.workout.mapper.ExerciseTemplateMapper;
import com.fitness.workout.repository.ExerciseTemplateRepository;
import com.fitness.workout.repository.ExerciseTemplateSpecification;
import com.fitness.workout.service.ExerciseTemplateService;
import com.fitness.workout.util.ListUtils;
import com.fitness.workout.validation.ExerciseTemplateValidator;
import lombok.AllArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Implementación del servicio de catálogo de ejercicios.
 *
 * Gestiona el CRUD de ejercicios "plantilla" que existen independientemente
 * de cualquier rutina. El frontend los lista para que el usuario elija
 * cuáles añadir a su rutina.
 */
@Service
@Transactional
@AllArgsConstructor
public class ExerciseTemplateServiceImpl implements ExerciseTemplateService {

    private final ExerciseTemplateRepository exerciseTemplateRepository;
    private final ExerciseTemplateMapper exerciseTemplateMapper;
    private final ExerciseTemplateValidator exerciseTemplateValidator;

    @Override
    public ExerciseTemplateResponse create(ExerciseTemplateRequest request) {
        ExerciseTemplateEntity entity = exerciseTemplateMapper.toEntity(request);
        ExerciseTemplateEntity saved = exerciseTemplateRepository.save(entity);
        return exerciseTemplateMapper.toResponse(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public ExerciseTemplateResponse findById(Long id) {
        ExerciseTemplateEntity entity = exerciseTemplateRepository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException(
                        "No se encontró el ejercicio con id: " + id));
        return exerciseTemplateMapper.toResponse(entity);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ExerciseTemplateResponse> findAll() {
        return exerciseTemplateRepository.findAll().stream()
                .map(exerciseTemplateMapper::toResponse)
                .toList();
    }

    @Override
    public ExerciseTemplateResponse update(Long id, ExerciseTemplateRequest request) {
        ExerciseTemplateEntity entity = exerciseTemplateRepository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException(
                        "No se encontró el ejercicio con id: " + id));

        // Dirty checking: actualizamos los campos y JPA detecta los cambios automáticamente
        entity.setName(request.name());
        entity.setMuscleGroup(request.muscleGroup());
        entity.setImageUrl(request.imageUrl());
        entity.setVideoUrl(request.videoUrl());

        return exerciseTemplateMapper.toResponse(entity);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<ExerciseTemplateResponse> findByNameAndMuscleGroup(String name, MuscleGroup muscleGroup, Pageable pageable) {
        Specification<ExerciseTemplateEntity> specification = ExerciseTemplateSpecification.byName(name)
                .and(ExerciseTemplateSpecification.byMuscleGroup(muscleGroup));

        Page<ExerciseTemplateEntity> exerciseTemplateEntities = exerciseTemplateRepository.findAll(specification, pageable);

        if (ListUtils.isNullOrEmpty(exerciseTemplateEntities.getContent())) {
            return new PageResponse<>(List.of(), 0, 0, 0, 0, true, true);
        }

        List<ExerciseTemplateResponse> content = exerciseTemplateEntities.map(exerciseTemplateMapper::toResponse).getContent();
        return new PageResponse<>(
                content,
                exerciseTemplateEntities.getNumber(),
                exerciseTemplateEntities.getSize(),
                exerciseTemplateEntities.getTotalElements(),
                exerciseTemplateEntities.getTotalPages(),
                exerciseTemplateEntities.isFirst(),
                exerciseTemplateEntities.isLast()
        );
    }

    @Override
    public void delete(Long id) {
        if (!exerciseTemplateRepository.existsById(id)) {
            throw new EntityNotFoundException(
                    "No se encontró el ejercicio con id: " + id);
        }
        // Después del 404: no tiene sentido contar usos de un ejercicio que no existe.
        exerciseTemplateValidator.validateForDelete(id);
        exerciseTemplateRepository.deleteById(id);
    }
}
