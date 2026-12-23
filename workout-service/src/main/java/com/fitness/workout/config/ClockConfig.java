package com.fitness.workout.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.validation.autoconfigure.ValidationConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneId;

/**
 * Reloj de la aplicación y zona horaria "de negocio" (qué día es "hoy" para los usuarios).
 *
 * El servidor sigue en UTC (práctica estándar: logs y timestamps comparables entre máquinas);
 * solo cambiamos la zona con la que Bean Validation decide qué es pasado/futuro.
 * Ver docs/setup-prod.md § 6.
 */
@Configuration
public class ClockConfig {

    // Fuente de tiempo como bean (y no Instant.now() suelto): los tests pueden sustituirla
    // por un Clock.fixed y reproducir cualquier hora, como las 23:30 UTC del bug.
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    // Zona de negocio como bean: la comparten el Validator y los servicios que necesitan la hora
    // del usuario (ej. MeasureServiceImpl), sin repetir el @Value en cada uno.
    @Bean
    public ZoneId businessZone(@Value("${app.time-zone}") ZoneId zone) {
        return zone;
    }

    // ClockProvider: el reloj que usan @Past, @PastOrPresent, @Future... para saber qué es "ahora".
    // Por defecto es el de la JVM (UTC en el contenedor); le damos la hora de España.
    // ValidationConfigurationCustomizer: gancho de Spring Boot para configurar el Validator que crea
    // él mismo (el mismo que usa @Valid en los controllers), sin tener que reemplazarlo entero.
    @Bean
    public ValidationConfigurationCustomizer clockProviderCustomizer(
            Clock clock, ZoneId businessZone) {
        return configuration -> configuration.clockProvider(() -> clock.withZone(businessZone));
    }
}
