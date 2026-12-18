package com.fitness.workout.converter;

import com.fitness.workout.enums.MuscleGroup;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StringToMuscleGroupConverterTest {

    private final StringToMuscleGroupConverter converter = new StringToMuscleGroupConverter();

    @Test
    void should_convertIgnoringCase_when_valueIsLowerOrMixedCase() {
        assertThat(converter.convert("glutes")).isEqualTo(MuscleGroup.GLUTES);
        assertThat(converter.convert("Chest")).isEqualTo(MuscleGroup.CHEST);
        assertThat(converter.convert("  back ")).isEqualTo(MuscleGroup.BACK);
    }

    @Test
    void should_returnNull_when_valueIsBlank() {
        assertThat(converter.convert("  ")).isNull();
    }

    @Test
    void should_throwIllegalArgument_when_valueIsUnknown() {
        assertThatThrownBy(() -> converter.convert("pecho"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
