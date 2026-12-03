package com.fitness.workout.service.impl;

import com.fitness.workout.dto.LoggedExerciseRequest;
import com.fitness.workout.dto.WorkoutSessionRequest;
import com.fitness.workout.dto.WorkoutSessionResponse;
import com.fitness.workout.entity.*;
import com.fitness.workout.exception.EntityNotFoundException;
import com.fitness.workout.mapper.LoggedSetMapper;
import com.fitness.workout.mapper.WorkoutSessionMapper;
import com.fitness.workout.repository.ExerciseTemplateRepository;
import com.fitness.workout.repository.RoutineRepository;
import com.fitness.workout.repository.UserRepository;
import com.fitness.workout.security.CurrentUser;
import com.fitness.workout.repository.WorkoutSessionRepository;
import com.fitness.workout.service.WorkoutSessionService;
import com.fitness.workout.util.ListUtils;
import com.fitness.workout.validation.WorkoutSessionValidator;
import lombok.AllArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
@AllArgsConstructor
@Transactional
public class WorkoutSessionServiceImpl implements WorkoutSessionService {

    private final WorkoutSessionRepository workoutSessionRepository;
    private final RoutineRepository routineRepository;
    private final WorkoutSessionMapper workoutSessionMapper;
    private final ExerciseTemplateRepository exerciseTemplateRepository;
    private final LoggedSetMapper loggedSetMapper;
    private final WorkoutSessionValidator workoutSessionValidator;
    private final UserRepository userRepository;
    private final CurrentUser currentUser;


    @Override
    public WorkoutSessionResponse createWorkoutSession(WorkoutSessionRequest workoutSessionRequest) {
        Long userId = currentUser.idUser();

        // Primero el dueño (404) y luego la regla de negocio (409): al revés, un 409 sobre la
        // rutina de otro usuario le confirmaría que existe y que entrenó ese día.
        RoutineEntity routine = routineRepository.findByIdAndProgramUserId(workoutSessionRequest.routineId(), userId)
                .orElseThrow(() -> new EntityNotFoundException("No se encontró la rutina con id: " + workoutSessionRequest.routineId()));

        workoutSessionValidator.validateForCreate(workoutSessionRequest);

        WorkoutSessionEntity workoutSessionEntity = workoutSessionMapper.toEntity(workoutSessionRequest);
        // El dueño sale del JWT. getReferenceById: proxy sin SELECT, para la FK basta el id.
        workoutSessionEntity.setUser(userRepository.getReferenceById(userId));
        workoutSessionEntity.setRoutine(routine);
        workoutSessionEntity.setRoutineName(routine.getName());
        addExercisesToWorkoutSession(workoutSessionEntity, workoutSessionRequest.exercises());

        WorkoutSessionEntity savedWorkoutSession = workoutSessionRepository.save(workoutSessionEntity);
        return workoutSessionMapper.toResponse(savedWorkoutSession);
    }

    @Override
    @Transactional(readOnly = true)
    public List<WorkoutSessionResponse> getBySessionDate(LocalDate sessionDateFrom, LocalDate sessionDateTo) {
        List<WorkoutSessionEntity> workoutSessions = workoutSessionRepository
                .findByUserIdAndSessionDateBetweenOrderBySessionDateDesc(currentUser.idUser(), sessionDateFrom, sessionDateTo);
        if (ListUtils.isNullOrEmpty(workoutSessions)) {
            return List.of();
        }
        return workoutSessionMapper.toResponseList(workoutSessions);
    }

    @Override
    @Transactional(readOnly = true)
    public WorkoutSessionResponse getById(Long id) {
       // Vacío tanto si no existe como si es de otro usuario → mismo 404, no revela nada.
       WorkoutSessionEntity workoutSessionEntity = workoutSessionRepository.findByIdAndUserId(id, currentUser.idUser())
               .orElseThrow(() -> new EntityNotFoundException("No se encontro la sesión de entrenamiento con id: " + id));
       return workoutSessionMapper.toResponse(workoutSessionEntity);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<WorkoutSessionResponse> getLatestWorkoutSessionByRoutineId(Long routineId) {
        // Optional.map transforma la entidad en response si existe, o propaga el vacío.
        // El controller mapea vacío → 204, presente → 200.
        // Con la rutina de otro usuario también sale vacío (204), igual que con una sin sesiones.
        return workoutSessionRepository.findFirstByUserIdAndRoutineIdOrderBySessionDateDesc(currentUser.idUser(), routineId)
                .map(workoutSessionMapper::toResponse);
    }

    @Override
    public void delete(Long id) {
        if (!workoutSessionRepository.existsByIdAndUserId(id, currentUser.idUser())) {
           throw new EntityNotFoundException("No se encontro la sesion de entrenamiento con id: " + id);
        }
        workoutSessionRepository.deleteById(id);
    }

    private void addExercisesToWorkoutSession(WorkoutSessionEntity workoutSessionEntity, List<LoggedExerciseRequest> exercises) {
        List<Long> idsExercisesTemplates = exercises.stream().map(LoggedExerciseRequest::exerciseTemplateId).toList();
        List<ExerciseTemplateEntity> exerciseTemplates = exerciseTemplateRepository.findAllById(idsExercisesTemplates);
        Map<Long, ExerciseTemplateEntity> exerciseTemplateEntityMap = exerciseTemplates.stream().collect(Collectors.toMap(
                ExerciseTemplateEntity::getId,
                template -> template
        ));

        for (LoggedExerciseRequest req : exercises) {
            ExerciseTemplateEntity template = exerciseTemplateEntityMap.get(req.exerciseTemplateId());

            if (template == null) {
                throw new EntityNotFoundException("No se encontró el ejercicio del catálogo con id: "
                        + req.exerciseTemplateId());
            }

            LoggedExerciseEntity loggedExercise = LoggedExerciseEntity.builder()
                    // Lado dueño de la relación (el que tiene @JoinColumn): sin esto,
                    // workout_session_id iría a NULL y fallaría el NOT NULL
                    .workoutSession(workoutSessionEntity)
                    .exerciseTemplate(template)
                    .orderInSession(req.orderInSession())
                    .notes(req.notes())
                    .build();

            List<LoggedSetEntity> sets = req.sets().stream()
                    .map(loggedSetMapper::toEntity)
                    .toList();
            sets.forEach(set -> set.setLoggedExercise(loggedExercise));
            loggedExercise.getSets().addAll(sets);

            // Lado inverso (mappedBy): es lo que hace que el cascade llegue a los hijos
            workoutSessionEntity.getExercises().add(loggedExercise);
        }

    }
}
