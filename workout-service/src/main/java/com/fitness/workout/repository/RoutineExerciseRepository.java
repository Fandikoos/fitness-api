package com.fitness.workout.repository;

import com.fitness.workout.entity.RoutineExerciseEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * Repositorio para acceder a los ejercicios vinculados a una rutina.
 *
 * Los ejercicios en rutina siempre pertenecen a una rutina, así que el query
 * más común será buscar todos los de una rutina concreta, ordenados por posición.
 */
@Repository
public interface RoutineExerciseRepository extends JpaRepository<RoutineExerciseEntity, Long> {

    // Buscar todos los ejercicios de una rutina, ordenados por su posición
    List<RoutineExerciseEntity> findByRoutineIdOrderByOrderInRoutineAsc(Long routineId);

    // Rutinas (de cualquier usuario) que usan el ejercicio. JPQL y no countBy...: "distinct" cuenta
    // rutinas, no filas, por si una rutina repite el mismo ejercicio. Lo usa ExerciseTemplateValidator.
    @Query("""
            select count(distinct re.routine.id) from RoutineExerciseEntity re
            where re.exerciseTemplate.id = :exerciseTemplateId
            """)
    long countRoutinesUsingExerciseTemplate(@Param("exerciseTemplateId") Long exerciseTemplateId);
}
