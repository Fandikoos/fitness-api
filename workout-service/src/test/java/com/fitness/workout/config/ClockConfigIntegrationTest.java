package com.fitness.workout.config;

import com.fitness.workout.TestcontainersConfiguration;
import com.fitness.workout.dto.WorkoutSessionRequest;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Comprueba que Spring Boot aplica el ClockProvider de ClockConfig a SU Validator
 * (el que usa @Valid en los controllers). ClockConfigTest prueba la lógica; este, el cableado.
 *
 * --- Por qué el año 2099 ---
 * Si el cableado fallara, el Validator usaría el reloj real. Con fechas de hoy el test pasaría
 * igualmente por casualidad; con una fecha futura de verdad, solo pasa si se usa nuestro reloj.
 */
@SpringBootTest
@Import({TestcontainersConfiguration.class, ClockConfigIntegrationTest.FixedClockConfig.class})
class ClockConfigIntegrationTest {

    // 2100-01-01 00:30 en España = 2099-12-31 23:30 UTC
    private static final Instant SPAIN_00_30_JAN_1_2100 = Instant.parse("2099-12-31T23:30:00Z");

    @TestConfiguration
    static class FixedClockConfig {
        // @Primary: sustituye al Clock.systemUTC() de ClockConfig en la inyección (servidor en UTC)
        @Bean
        @Primary
        Clock fixedServerClock() {
            return Clock.fixed(SPAIN_00_30_JAN_1_2100, ZoneOffset.UTC);
        }
    }

    @Autowired
    private Validator validator;

    @Test
    void should_acceptTodaysSession_when_springValidatorUsesSpainClock() {
        var violations = validator.validateValue(
                WorkoutSessionRequest.class, "sessionDate", LocalDate.of(2100, 1, 1));

        assertThat(violations).isEmpty();
    }
}
