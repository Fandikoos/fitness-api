package com.fitness.workout.dto;

import com.fitness.workout.config.ClockConfig;
import jakarta.validation.Configuration;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Validaciones de MeasureRequest, sin Spring: Validator real con el reloj de ClockConfig.
 */
class MeasureRequestTest {

    // 2026-12-10 00:30 en España = 2026-12-09 23:30 UTC (la hora del servidor)
    private static final Clock SERVER_CLOCK =
            Clock.fixed(Instant.parse("2026-12-09T23:30:00Z"), ZoneOffset.UTC);

    private final Validator validator = validatorWithClockConfig();

    @Test
    void should_acceptRequest_when_onlySomeMeasuresAreInformed() {
        MeasureRequest request = new MeasureRequest(
                new BigDecimal("75.50"), null, new BigDecimal("82"), null, null, null, null, null);

        assertThat(validator.validate(request)).isEmpty();
    }

    // Un caso por campo y límite, para detectar un rango copiado al campo equivocado
    @ParameterizedTest
    @CsvSource({
            "weightKg, 19.99", "weightKg, 400.01", "weightKg, -1", "weightKg, 75.555",
            "bicepsCm, 9.99", "bicepsCm, 100.01",
            "waistCm, 29.99", "waistCm, 300.01",
            "hipCm, 29.99", "hipCm, 300.01",
            "chestCm, 29.99", "chestCm, 300.01",
            "neckCm, 14.99", "neckCm, 100.01",
            "thighCm, 14.99", "thighCm, 150.01"
    })
    void should_rejectMeasure_when_valueIsOutOfRangeOrTooPrecise(String field, BigDecimal value) {
        assertThat(validator.validateValue(MeasureRequest.class, field, value)).isNotEmpty();
    }

    @Test
    void should_acceptMeasuredAt_when_itIsPastInSpainButFutureInUtc() {
        assertThat(validator.validateValue(MeasureRequest.class, "measuredAt",
                LocalDateTime.of(2026, 12, 10, 0, 15))).isEmpty();
    }

    @Test
    void should_rejectMeasuredAt_when_itIsFutureInSpain() {
        assertThat(validator.validateValue(MeasureRequest.class, "measuredAt",
                LocalDateTime.of(2026, 12, 10, 0, 45))).isNotEmpty();
    }

    private static Validator validatorWithClockConfig() {
        Configuration<?> configuration = Validation.byDefaultProvider().configure();
        new ClockConfig().clockProviderCustomizer(SERVER_CLOCK, ZoneId.of("Europe/Madrid")).customize(configuration);
        return configuration.buildValidatorFactory().getValidator();
    }
}
