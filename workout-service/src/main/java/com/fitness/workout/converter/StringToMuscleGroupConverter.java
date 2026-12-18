package com.fitness.workout.converter;

import com.fitness.workout.enums.MuscleGroup;
import org.springframework.core.convert.converter.Converter;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * Convierte el texto de un @RequestParam / @PathVariable en {@link MuscleGroup}
 * sin distinguir mayúsculas ("glutes", "Glutes" y "GLUTES" → GLUTES).
 *
 * Por defecto Spring usa Enum.valueOf, que es sensible a mayúsculas. Al ser un @Component,
 * Spring Boot registra este Converter en el ConversionService de Spring MVC y se aplica
 * a todos los endpoints. No afecta al JSON del body (ese lo deserializa Jackson).
 */
@Component
public class StringToMuscleGroupConverter implements Converter<String, MuscleGroup> {

    @Override
    public MuscleGroup convert(String source) {
        // Un parámetro vacío (?muscleGroup=) se trata como "sin filtro", igual que si no viniera
        if (source.isBlank()) {
            return null;
        }
        // Locale.ROOT: evita sorpresas con locales como el turco, donde "i".toUpperCase() ≠ "I".
        // Si el valor no existe, valueOf lanza IllegalArgumentException → Spring la envuelve en
        // MethodArgumentTypeMismatchException → GlobalExceptionHandler responde 400 con los valores válidos.
        return MuscleGroup.valueOf(source.trim().toUpperCase(Locale.ROOT));
    }
}
