package com.fitness.workout.config;

import com.fitness.workout.dto.WorkoutSessionRequest;
import jakarta.validation.Configuration;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Bug de zona horaria de @PastOrPresent en sessionDate (docs/setup-prod.md § 6).
 *
 * El servidor (contenedor) va en UTC. A las 00:30 en España todavía son las 23:30 UTC del día
 * anterior, así que "hoy" para el usuario era "mañana" para el servidor → 400.
 *
 * Test unitario (sin Spring): construye un Validator real de Hibernate Validator y le aplica
 * el mismo ValidationConfigurationCustomizer que Spring Boot aplica al suyo.
 */
class ClockConfigTest {

    private static final ZoneId SPAIN = ZoneId.of("Europe/Madrid");
    // 2026-12-10 00:30 en España (UTC+1 en invierno) = 2026-12-09 23:30 UTC
    private static final Instant SPAIN_00_30_DEC_10 = Instant.parse("2026-12-09T23:30:00Z");
    // Reloj del servidor: el contenedor no tiene zona configurada, así que va en UTC
    private static final Clock SERVER_CLOCK = Clock.fixed(SPAIN_00_30_DEC_10, ZoneOffset.UTC);

    @Test
    void should_rejectTodaysSession_when_validatorUsesServerUtcClock() {
        // Reproduce el bug: sin nuestro ClockProvider, "hoy" se calcula en UTC (día 9)
        Validator validator = Validation.byDefaultProvider().configure()
                .clockProvider(() -> SERVER_CLOCK)
                .buildValidatorFactory().getValidator();

        assertThat(validateSessionDate(validator, LocalDate.of(2026, 12, 10))).isNotEmpty();
    }

    @Test
    void should_acceptTodaysSession_when_itIsPastMidnightInSpainButNotInUtc() {
        Validator validator = validatorWithClockConfig(SERVER_CLOCK);

        assertThat(validateSessionDate(validator, LocalDate.of(2026, 12, 10))).isEmpty();
    }

    @Test
    void should_rejectSession_when_dateIsTomorrowInSpain() {
        // El arreglo no puede abrir la puerta a fechas futuras de verdad
        Validator validator = validatorWithClockConfig(SERVER_CLOCK);

        assertThat(validateSessionDate(validator, LocalDate.of(2026, 12, 11))).isNotEmpty();
    }

    @Test
    void should_acceptYesterdaysSession_when_clockIsInSpain() {
        Validator validator = validatorWithClockConfig(SERVER_CLOCK);

        assertThat(validateSessionDate(validator, LocalDate.of(2026, 12, 9))).isEmpty();
    }

    // Validator configurado como en la app: el reloj del servidor (UTC) + el customizer de ClockConfig
    private Validator validatorWithClockConfig(Clock serverClock) {
        Configuration<?> configuration = Validation.byDefaultProvider().configure();
        new ClockConfig().clockProviderCustomizer(serverClock, SPAIN).customize(configuration);
        return configuration.buildValidatorFactory().getValidator();
    }

    // Valida solo el campo sessionDate, sin construir un request completo
    private java.util.Set<?> validateSessionDate(Validator validator, LocalDate sessionDate) {
        return validator.validateValue(WorkoutSessionRequest.class, "sessionDate", sessionDate);
    }
}
