package com.fitness.workout.repository;

import com.fitness.workout.entity.ExerciseTemplateEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.stereotype.Repository;

/**
 * Repositorio para acceder al catálogo de ejercicios en la BD.
 *
 * JpaSpecificationExecutor añade findAll(Specification, Pageable): las búsquedas con
 * filtros opcionales se montan combinando {@link ExerciseTemplateSpecification}.
 */
@Repository
public interface ExerciseTemplateRepository extends JpaRepository<ExerciseTemplateEntity, Long>,
        JpaSpecificationExecutor<ExerciseTemplateEntity> {
}
