package com.fitness.workout.validation;

import com.fitness.workout.dto.MeasureRequest;
import com.fitness.workout.exception.BusinessValidationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MeasureValidatorTest {

    private final MeasureValidator validator = new MeasureValidator();

    // Una vez por medida: detecta si alguna se queda fuera de la comprobación
    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3, 4, 5, 6})
    void should_notThrow_when_onlyOneMeasureIsInformed(int informed) {
        BigDecimal[] m = new BigDecimal[7];
        m[informed] = new BigDecimal("50");

        assertThatCode(() -> validator.validateRequest(
                new MeasureRequest(m[0], m[1], m[2], m[3], m[4], m[5], m[6], null)))
                .doesNotThrowAnyException();
    }

    @Test
    void should_throw_when_onlyDateIsInformed() {
        MeasureRequest request = new MeasureRequest(
                null, null, null, null, null, null, null, LocalDateTime.of(2026, 12, 1, 8, 0));

        assertThatThrownBy(() -> validator.validateRequest(request))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessage("Debes indicar al menos una medida");
    }

    @Test
    void should_throw_when_measuredAtYearIsMistyped() {
        assertThatThrownBy(() -> validator.validateRequest(requestAt(LocalDateTime.of(26, 11, 1, 8, 0))))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessage("La fecha de la medida no puede ser anterior a 2000-01-01");
    }

    @Test
    void should_notThrow_when_measuredAtIsExactlyTheMinimum() {
        assertThatCode(() -> validator.validateRequest(requestAt(LocalDateTime.of(2000, 1, 1, 0, 0))))
                .doesNotThrowAnyException();
    }

    @Test
    void should_notThrow_when_rangeIsOneDayOrCoversTheLimits() {
        LocalDate day = LocalDate.of(2026, 11, 1);

        assertThatCode(() -> validator.validateDateRange(day, day)).doesNotThrowAnyException();
        assertThatCode(() -> validator.validateDateRange(MeasureValidator.MIN_DATE, MeasureValidator.MAX_DATE))
                .doesNotThrowAnyException();
    }

    @Test
    void should_throw_when_fromIsAfterTo() {
        assertThatThrownBy(() -> validator.validateDateRange(LocalDate.of(2026, 11, 30), LocalDate.of(2026, 11, 1)))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessage("La fecha 'from' no puede ser posterior a 'to'");
    }

    @Test
    void should_throw_when_rangeIsOutsideLimits() {
        LocalDate day = LocalDate.of(2026, 11, 1);

        assertThatThrownBy(() -> validator.validateDateRange(LocalDate.MIN, day))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> validator.validateDateRange(day, LocalDate.MAX))
                .isInstanceOf(BusinessValidationException.class);
    }

    private static MeasureRequest requestAt(LocalDateTime measuredAt) {
        return new MeasureRequest(new BigDecimal("75"), null, null, null, null, null, null, measuredAt);
    }
}
