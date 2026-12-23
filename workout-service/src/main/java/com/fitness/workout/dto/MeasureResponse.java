package com.fitness.workout.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

// Sin datos del usuario: cada uno solo ve sus propias medidas, así que el dueño sobra.
public record MeasureResponse(
        Long id,
        BigDecimal weightKg,
        BigDecimal bicepsCm,
        BigDecimal waistCm,
        BigDecimal hipCm,
        BigDecimal chestCm,
        BigDecimal neckCm,
        BigDecimal thighCm,
        LocalDateTime measuredAt
) {
}
