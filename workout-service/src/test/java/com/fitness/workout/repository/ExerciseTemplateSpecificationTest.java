package com.fitness.workout.repository;

import com.fitness.workout.TestcontainersConfiguration;
import com.fitness.workout.entity.ExerciseTemplateEntity;
import com.fitness.workout.enums.MuscleGroup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.context.TestPropertySource;

import java.util.List;

import static com.fitness.workout.repository.ExerciseTemplateSpecification.byMuscleGroup;
import static com.fitness.workout.repository.ExerciseTemplateSpecification.byName;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests de las Specifications del catálogo contra MySQL real (Testcontainers).
 *
 * Con mocks no se puede probar un filtro: la Specification es una lambda que solo
 * se convierte en SQL dentro de Hibernate. Además, ignorar mayúsculas y acentos depende
 * de la collation de MySQL (utf8mb4_0900_ai_ci), que H2 no reproduce.
 *
 * La BD ya trae el catálogo sembrado por Flyway (V1), así que los ejercicios de prueba
 * usan el prefijo inventado "Zqx" para no chocar con los reales.
 */
@DataJpaTest
@TestPropertySource(properties = "spring.test.database.replace=none")
@Import(TestcontainersConfiguration.class)
class ExerciseTemplateSpecificationTest {

    @Autowired
    private ExerciseTemplateRepository repository;

    @BeforeEach
    void setUp() {
        // Cada @Test hace rollback al acabar (@DataJpaTest), así que no hay que limpiar
        repository.saveAll(List.of(
                build("Zqx Press Banca", MuscleGroup.CHEST),
                build("Zqx Press Militar", MuscleGroup.SHOULDERS),
                build("Zqx Sentadílla Búlgara", MuscleGroup.QUADRICEPS)
        ));
    }

    @Test
    void should_returnOnlyMatchingTemplates_when_nameAndMuscleGroupAreCombined() {
        List<String> names = namesOf(byName("zqx press").and(byMuscleGroup(MuscleGroup.CHEST)));

        assertThat(names).containsExactly("Zqx Press Banca");
    }

    @Test
    void should_matchIgnoringCase_when_nameIsUpperCase() {
        List<String> names = namesOf(byName("ZQX PRESS"));

        assertThat(names).containsExactlyInAnyOrder("Zqx Press Banca", "Zqx Press Militar");
    }

    @Test
    void should_matchIgnoringAccents_when_nameHasNoAccents() {
        List<String> names = namesOf(byName("zqx sentadilla bulgara"));

        assertThat(names).containsExactly("Zqx Sentadílla Búlgara");
    }

    @Test
    void should_trimName_when_nameHasSurroundingSpaces() {
        List<String> names = namesOf(byName("   zqx press banca  "));

        assertThat(names).containsExactly("Zqx Press Banca");
    }

    @Test
    void should_ignoreNameFilter_when_nameIsShorterThanMinimumAfterTrim() {
        // "  zq  " mide 6, pero tras el trim son 2 caracteres → no filtra por nombre
        long withShortName = repository.count(byName("  zq  ").and(byMuscleGroup(MuscleGroup.CHEST)));
        long onlyMuscleGroup = repository.count(byMuscleGroup(MuscleGroup.CHEST));

        assertThat(withShortName).isEqualTo(onlyMuscleGroup);
    }

    @Test
    void should_returnWholeCatalog_when_filtersAreNull() {
        long count = repository.count(byName(null).and(byMuscleGroup(null)));

        assertThat(count).isEqualTo(repository.count());
    }

    @Test
    void should_treatWildcardsLiterally_when_nameContainsLikeWildcards() {
        // Sin escapar, "_" casaría con cualquier carácter y "zqx_press" encontraría "Zqx Press..."
        assertThat(namesOf(byName("zqx_press"))).isEmpty();
        assertThat(namesOf(byName("zqx%banca"))).isEmpty();
    }

    private List<String> namesOf(Specification<ExerciseTemplateEntity> specification) {
        return repository.findAll(specification).stream()
                .map(ExerciseTemplateEntity::getName)
                .toList();
    }

    private ExerciseTemplateEntity build(String name, MuscleGroup muscleGroup) {
        return ExerciseTemplateEntity.builder()
                .name(name)
                .muscleGroup(muscleGroup)
                .build();
    }
}
