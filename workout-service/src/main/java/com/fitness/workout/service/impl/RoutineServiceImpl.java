package com.fitness.workout.service.impl;

import com.fitness.workout.dto.RoutineExerciseRequest;
import com.fitness.workout.dto.RoutineRequest;
import com.fitness.workout.dto.RoutineResponse;
import com.fitness.workout.entity.ExerciseSetEntity;
import com.fitness.workout.entity.ExerciseTemplateEntity;
import com.fitness.workout.entity.ProgramEntity;
import com.fitness.workout.entity.RoutineEntity;
import com.fitness.workout.entity.RoutineExerciseEntity;
import com.fitness.workout.enums.DayOfWeek;
import com.fitness.workout.exception.EntityNotFoundException;
import com.fitness.workout.mapper.ExerciseSetMapper;
import com.fitness.workout.mapper.RoutineMapper;
import com.fitness.workout.repository.ExerciseTemplateRepository;
import com.fitness.workout.repository.ProgramRepository;
import com.fitness.workout.repository.RoutineRepository;
import com.fitness.workout.security.CurrentUser;
import com.fitness.workout.service.RoutineService;
import com.fitness.workout.util.ListUtils;
import com.fitness.workout.validation.RoutineValidator;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Implementación del servicio de rutinas.
 *
 * @Service marca esta clase como un bean de la capa de servicio.
 * Spring lo detecta automáticamente y lo registra en el contexto de la app.
 *
 * @Transactional a nivel de clase hace que todos los métodos públicos
 * se ejecuten dentro de una transacción de BD. Si algo falla, se hace rollback
 * automático y la BD queda en un estado consistente.
 */
@Slf4j
@Service
@Transactional
@AllArgsConstructor
public class RoutineServiceImpl implements RoutineService {

    private final RoutineRepository routineRepository;
    private final ProgramRepository programRepository;
    private final ExerciseTemplateRepository exerciseTemplateRepository;
    private final RoutineMapper routineMapper;
    private final ExerciseSetMapper exerciseSetMapper;
    private final RoutineValidator routineValidator;
    private final CurrentUser currentUser;

    @Override
    public RoutineResponse create(RoutineRequest request) {
        // Primero el dueño (404) y luego las reglas de negocio: si validáramos antes, un 409
        // "ya hay rutina ese día en el programa X" confirmaría que el programa ajeno existe.
        ProgramEntity program = findOwnedProgram(request.programId());
        routineValidator.validateForCreate(request);

        RoutineEntity routine = routineMapper.toEntity(request);
        routine.setProgram(program);

        // Si se envían ejercicios en la creación, los vinculamos
        addExercisesToRoutine(routine, request.exercises());

        RoutineEntity saved = routineRepository.save(routine);
        return routineMapper.toResponse(saved);
    }

    // readOnly = true optimiza la transacción: Hibernate no necesita
    // comprobar cambios (dirty checking) al final, mejorando el rendimiento.
    @Override
    @Transactional(readOnly = true)
    public RoutineResponse findById(Long id) {
        return routineMapper.toResponse(findOwnedRoutine(id));
    }

    @Override
    @Transactional(readOnly = true)
    public List<RoutineResponse> findAll() {
        return routineMapper.toResponseList(routineRepository.findAllByProgramUserId(currentUser.idUser()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<RoutineResponse> findByDayOfWeek(DayOfWeek dayOfWeek) {
        return routineMapper.toResponseList(
                routineRepository.findByProgramUserIdAndDayOfWeek(currentUser.idUser(), dayOfWeek));
    }

    @Override
    public RoutineResponse update(Long id, RoutineRequest request) {
        RoutineEntity routine = findOwnedRoutine(id);
        // Si la rutina se mueve de programa, el programa destino también tiene que ser tuyo.
        ProgramEntity program = findOwnedProgram(request.programId());

        routineValidator.validateForUpdate(id, request);

        // Actualizamos los campos simples de la rutina
        routine.setName(request.name());
        routine.setDayOfWeek(request.dayOfWeek());
        routine.setDescription(request.description());
        routine.setProgram(program);

        // Para actualizar los ejercicios, limpiamos la lista actual y añadimos los nuevos.
        // orphanRemoval = true se encarga de borrar de la BD los que ya no están.
        routine.getRoutineExercises().clear();
        addExercisesToRoutine(routine, request.exercises());

        // No necesitamos llamar a save() explícitamente: como la entidad está
        // "managed" (cargada dentro de la transacción), JPA detecta los cambios
        // automáticamente al final de la transacción (dirty checking).
        return routineMapper.toResponse(routine);
    }

    @Override
    public void delete(Long id) {
        if (!routineRepository.existsByIdAndProgramUserId(id, currentUser.idUser())) {
            throw new EntityNotFoundException(
                    "No se encontró la rutina con id: " + id);
        }
        // deleteById borra la rutina y, gracias a cascade ALL,
        // también todos sus ejercicios vinculados y sus series.
        routineRepository.deleteById(id);
    }

    @Override
    @Transactional(readOnly = true)
    public List<RoutineResponse> findByProgramId(Long programId) {
        // Comprobamos el dueño una vez en el programa; sus rutinas lo heredan.
        if (!programRepository.existsByIdAndUserId(programId, currentUser.idUser())) {
            throw new EntityNotFoundException("No se encontró el programa con id: " + programId);
        }
        return routineMapper.toResponseList(routineRepository.findByProgramId(programId));
    }

    /**
     * Rutina del usuario actual o 404 (mismo mensaje si no existe o si es de otro).
     */
    private RoutineEntity findOwnedRoutine(Long id) {
        return routineRepository.findByIdAndProgramUserId(id, currentUser.idUser())
                .orElseThrow(() -> new EntityNotFoundException(
                        "No se encontró la rutina con id: " + id));
    }

    /**
     * Programa del usuario actual o 404. Se usa para el programId que llega en el request:
     * sin esto, B podría colgar rutinas en el programa de A.
     */
    private ProgramEntity findOwnedProgram(Long programId) {
        return programRepository.findByIdAndUserId(programId, currentUser.idUser())
                .orElseThrow(() -> new EntityNotFoundException(
                        "No se encontró el programa con id: " + programId));
    }

    /**
     * Convierte los RoutineExerciseRequest a entidades y los vincula a la rutina.
     * Para cada ejercicio, busca el template correspondiente en la BD y establece
     * las relaciones bidireccionales (routine ↔ routineExercise ↔ sets).
     */
    private void addExercisesToRoutine(RoutineEntity routine, List<RoutineExerciseRequest> exerciseRequests) {
        if (ListUtils.isNullOrEmpty(exerciseRequests)) {
            return;
        }

        for (RoutineExerciseRequest req : exerciseRequests) {
            ExerciseTemplateEntity template = exerciseTemplateRepository.findById(req.exerciseTemplateId())
                    .orElseThrow(() -> new EntityNotFoundException(
                            "No se encontró el ejercicio del catálogo con id: " + req.exerciseTemplateId()));

            RoutineExerciseEntity routineExercise = RoutineExerciseEntity.builder()
                    .exerciseTemplate(template)
                    .routine(routine)
                    .orderInRoutine(req.orderInRoutine())
                    .notes(req.notes())
                    .build();

            // Mapeamos las series y establecemos la relación bidireccional
            if (req.sets() != null) {
                List<ExerciseSetEntity> sets = req.sets().stream()
                        .map(exerciseSetMapper::toEntity)
                        .toList();
                sets.forEach(set -> set.setRoutineExercise(routineExercise));
                routineExercise.getSets().addAll(sets);
            }

            routine.getRoutineExercises().add(routineExercise);
        }
    }
}
