package com.fitness.workout.validation;

import com.fitness.workout.exception.ConflictException;
import com.fitness.workout.repository.LoggedExerciseRepository;
import com.fitness.workout.repository.RoutineExerciseRepository;
import lombok.AllArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Reglas de negocio del catálogo de ejercicios (ExerciseTemplate).
 *
 * @Component para inyectarlo en ExerciseTemplateServiceImpl; separado del servicio (SRP) para
 * probar cada regla de forma aislada, igual que RoutineValidator.
 */
@Component
@AllArgsConstructor
public class ExerciseTemplateValidator {

    private final RoutineExerciseRepository routineExerciseRepository;
    private final LoggedExerciseRepository loggedExerciseRepository;

    /**
     * Un ejercicio en uso no se puede borrar: las FK de routine_exercises y logged_exercises lo
     * impedirían igualmente, pero con un 409 genérico. Comprobarlo antes permite un mensaje que el
     * front puede enseñar tal cual. Cuenta usos de TODOS los usuarios: solo llega aquí un ADMIN.
     */
    public void validateForDelete(Long exerciseTemplateId) {
        long routines = routineExerciseRepository.countRoutinesUsingExerciseTemplate(exerciseTemplateId);
        long sessions = loggedExerciseRepository.countSessionsUsingExerciseTemplate(exerciseTemplateId);

        if (routines == 0 && sessions == 0) {
            return;
        }

        List<String> usages = new ArrayList<>();
        if (routines > 0) {
            usages.add(plural(routines, "rutina", "rutinas"));
        }
        if (sessions > 0) {
            usages.add(plural(sessions, "sesión registrada", "sesiones registradas"));
        }
        throw new ConflictException(
                "El ejercicio se usa en " + String.join(" y ", usages) + " y no se puede borrar");
    }

    private static String plural(long count, String singular, String pluralForm) {
        return count + " " + (count == 1 ? singular : pluralForm);
    }
}
