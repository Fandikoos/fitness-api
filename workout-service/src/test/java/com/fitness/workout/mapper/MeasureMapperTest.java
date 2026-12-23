package com.fitness.workout.mapper;

import com.fitness.workout.dto.MeasureRequest;
import com.fitness.workout.entity.MeasureEntity;
import com.fitness.workout.entity.UserEntity;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Solo se prueba updateEntity: es el único método con reglas propias sobre los null.
 */
class MeasureMapperTest {

    private static final LocalDateTime ORIGINAL_DATE = LocalDateTime.of(2026, 12, 1, 8, 0);

    // Mappers.getMapper devuelve la implementación generada sin levantar Spring
    private final MeasureMapper mapper = Mappers.getMapper(MeasureMapper.class);

    @Test
    void should_keepDateAndOwnerAndClearMissingMeasures_when_requestOmitsThem() {
        UserEntity owner = UserEntity.builder().id(7L).build();
        MeasureEntity entity = existingMeasure(owner);

        mapper.updateEntity(new MeasureRequest(
                new BigDecimal("74"), null, null, null, null, null, null, null), entity);

        assertThat(entity.getId()).isEqualTo(1L);
        assertThat(entity.getUser()).isSameAs(owner);
        assertThat(entity.getMeasuredAt()).isEqualTo(ORIGINAL_DATE);
        assertThat(entity.getWeightKg()).isEqualByComparingTo("74");
        assertThat(entity.getWaistCm()).isNull();
    }

    @Test
    void should_changeDate_when_requestIncludesIt() {
        MeasureEntity entity = existingMeasure(null);
        LocalDateTime newDate = LocalDateTime.of(2026, 12, 2, 9, 30);

        mapper.updateEntity(new MeasureRequest(
                new BigDecimal("74"), null, null, null, null, null, null, newDate), entity);

        assertThat(entity.getMeasuredAt()).isEqualTo(newDate);
    }

    private static MeasureEntity existingMeasure(UserEntity owner) {
        return MeasureEntity.builder()
                .id(1L)
                .user(owner)
                .weightKg(new BigDecimal("75"))
                .waistCm(new BigDecimal("82"))
                .measuredAt(ORIGINAL_DATE)
                .build();
    }
}
