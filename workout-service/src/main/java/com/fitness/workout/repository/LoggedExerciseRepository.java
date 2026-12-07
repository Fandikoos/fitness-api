package com.fitness.workout.repository;

import com.fitness.workout.entity.LoggedExerciseEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/**
 * Repositorio de ejercicios registrados en sesiones.
 *
 * Normalmente se guardan y borran en cascada desde WorkoutSessionEntity, así que no hace falta
 * un repositorio para el CRUD; existe para consultas que cruzan sesiones, como la de abajo.
 */
@Repository
public interface LoggedExerciseRepository extends JpaRepository<LoggedExerciseEntity, Long> {

    // Sesiones (de cualquier usuario) en las que se registró el ejercicio. logged_exercises guarda
    // una FK al catálogo, no una copia del nombre (V7): borrarlo rompería el historial.
    @Query("""
            select count(distinct le.workoutSession.id) from LoggedExerciseEntity le
            where le.exerciseTemplate.id = :exerciseTemplateId
            """)
    long countSessionsUsingExerciseTemplate(@Param("exerciseTemplateId") Long exerciseTemplateId);
}
