package com.fitness.workout.repository;

import com.fitness.workout.entity.ExerciseTemplateEntity;
import com.fitness.workout.enums.MuscleGroup;
import com.fitness.workout.util.StringUtils;
import org.springframework.data.jpa.domain.Specification;

/**
 * Filtros reutilizables del catálogo de ejercicios para JpaSpecificationExecutor.
 *
 * Cada Specification es un trozo de WHERE (Criteria API) que se combina con and()/or().
 * Se eligió frente a @Query con "(:name IS NULL OR ...)" porque cada filtro nuevo
 * (ej. equipamiento) es un método más, sin reescribir una query que crece con cada parámetro.
 * Un filtro "vacío" devuelve conjunction() (= 1=1), que no restringe nada.
 */
public final class ExerciseTemplateSpecification {

    // Por debajo de esto el LIKE casaría con casi todo el catálogo: se ignora el filtro
    public static final int MIN_NAME_LENGTH = 3;

    private ExerciseTemplateSpecification() {
        throw new UnsupportedOperationException("Utility class");
    }

    public static Specification<ExerciseTemplateEntity> byName(String name) {
        return (root, query, criteriaBuilder) -> {
            // trim antes de medir: "  a " no debe contar como 4 caracteres
            String term = StringUtils.isNullOrEmpty(name) ? "" : name.trim();
            if (term.length() < MIN_NAME_LENGTH) {
                return criteriaBuilder.conjunction();
            }
            // Sin lower(): la collation utf8mb4_0900_ai_ci de la columna ya ignora mayúsculas y acentos.
            // Con el % inicial MySQL no puede usar un índice; con un catálogo pequeño no importa.
            return criteriaBuilder.like(root.get("name"), "%" + escapeLike(term) + "%", '\\');
        };
    }

    public static Specification<ExerciseTemplateEntity> byMuscleGroup(MuscleGroup muscleGroup) {
        return (root, query, criteriaBuilder) -> muscleGroup == null
                ? criteriaBuilder.conjunction()
                : criteriaBuilder.equal(root.get("muscleGroup"), muscleGroup);
    }

    // % y _ son comodines de LIKE: se escapan para que "100%" busque el texto literal
    private static String escapeLike(String term) {
        return term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
