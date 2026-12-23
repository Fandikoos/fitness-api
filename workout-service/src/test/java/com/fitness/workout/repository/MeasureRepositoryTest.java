package com.fitness.workout.repository;

import com.fitness.workout.TestcontainersConfiguration;
import com.fitness.workout.entity.MeasureEntity;
import com.fitness.workout.entity.UserEntity;
import com.fitness.workout.enums.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests de integración de MeasureRepository contra MySQL real (ver WorkoutSessionRepositoryTest
 * para el porqué de cada anotación).
 */
@DataJpaTest
@TestPropertySource(properties = "spring.test.database.replace=none")
@Import(TestcontainersConfiguration.class)
class MeasureRepositoryTest {

    private static final LocalDateTime FROM = LocalDateTime.of(2026, 12, 1, 0, 0);
    private static final LocalDateTime TO = LocalDateTime.of(2027, 1, 1, 0, 0);

    @Autowired
    private MeasureRepository measureRepository;

    @Autowired
    private UserRepository userRepository;

    private UserEntity userA;
    private UserEntity userB;

    @BeforeEach
    void setUp() {
        userA = saveUser("measures-a@test.com");
        userB = saveUser("measures-b@test.com");
    }

    @Test
    void should_returnOnlyOwnMeasuresInRangeOrderedByDate_when_searchingByRange() {
        MeasureEntity last = saveMeasure(userA, TO.minusSeconds(1));
        MeasureEntity first = saveMeasure(userA, FROM);
        saveMeasure(userA, FROM.minusSeconds(1));
        saveMeasure(userA, TO);
        saveMeasure(userB, FROM.plusDays(5));

        assertThat(measureRepository.findByUserIdInRange(userA.getId(), FROM, TO))
                .extracting(MeasureEntity::getId)
                .containsExactly(first.getId(), last.getId());
    }

    @Test
    void should_returnEmpty_when_measureBelongsToAnotherUser() {
        MeasureEntity measure = saveMeasure(userA, FROM);

        assertThat(measureRepository.findByIdAndUserId(measure.getId(), userA.getId())).isPresent();
        assertThat(measureRepository.findByIdAndUserId(measure.getId(), userB.getId())).isEmpty();
    }

    private UserEntity saveUser(String email) {
        return userRepository.save(UserEntity.builder()
                .email(email).passwordHash("{noop}x").displayName("Test").role(Role.USER).build());
    }

    private MeasureEntity saveMeasure(UserEntity user, LocalDateTime measuredAt) {
        return measureRepository.saveAndFlush(MeasureEntity.builder()
                .user(user).weightKg(new BigDecimal("75.50")).measuredAt(measuredAt).build());
    }
}
