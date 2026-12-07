package com.fitness.workout.validation;

import com.fitness.workout.exception.ConflictException;
import com.fitness.workout.repository.LoggedExerciseRepository;
import com.fitness.workout.repository.RoutineExerciseRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/**
 * Tests unitarios de ExerciseTemplateValidator: cuándo se bloquea el borrado y qué dice el mensaje
 * (lo enseña el front tal cual, así que el texto exacto importa).
 */
@ExtendWith(MockitoExtension.class)
class ExerciseTemplateValidatorTest {

    private static final Long TEMPLATE_ID = 1L;

    @Mock
    private RoutineExerciseRepository routineExerciseRepository;

    @Mock
    private LoggedExerciseRepository loggedExerciseRepository;

    @InjectMocks
    private ExerciseTemplateValidator exerciseTemplateValidator;

    @Test
    void should_notThrow_when_templateIsNotUsed() {
        givenUsages(0, 0);

        assertThatCode(() -> exerciseTemplateValidator.validateForDelete(TEMPLATE_ID))
                .doesNotThrowAnyException();
    }

    @Test
    void should_throwConflictWithRoutineCount_when_templateUsedOnlyInRoutines() {
        givenUsages(3, 0);

        assertThatThrownBy(() -> exerciseTemplateValidator.validateForDelete(TEMPLATE_ID))
                .isInstanceOf(ConflictException.class)
                .hasMessage("El ejercicio se usa en 3 rutinas y no se puede borrar");
    }

    @Test
    void should_throwConflictWithSessionCount_when_templateUsedOnlyInSessions() {
        givenUsages(0, 1);

        assertThatThrownBy(() -> exerciseTemplateValidator.validateForDelete(TEMPLATE_ID))
                .isInstanceOf(ConflictException.class)
                .hasMessage("El ejercicio se usa en 1 sesión registrada y no se puede borrar");
    }

    @Test
    void should_throwConflictWithBothCounts_when_templateUsedInRoutinesAndSessions() {
        givenUsages(1, 12);

        assertThatThrownBy(() -> exerciseTemplateValidator.validateForDelete(TEMPLATE_ID))
                .isInstanceOf(ConflictException.class)
                .hasMessage("El ejercicio se usa en 1 rutina y 12 sesiones registradas y no se puede borrar");
    }

    private void givenUsages(long routines, long sessions) {
        when(routineExerciseRepository.countRoutinesUsingExerciseTemplate(TEMPLATE_ID)).thenReturn(routines);
        when(loggedExerciseRepository.countSessionsUsingExerciseTemplate(TEMPLATE_ID)).thenReturn(sessions);
    }
}
