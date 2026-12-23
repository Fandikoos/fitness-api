package com.fitness.workout.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.OptBoolean;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Medidas corporales tomadas en un momento concreto. Sirve para crear y para actualizar.
 *
 * Todas las medidas son opcionales: Bean Validation ignora los null, así que los rangos solo
 * se comprueban en las que vienen informadas. Los rangos son amplios a propósito: buscan
 * errores de tecleo (755 en vez de 75.5), no juzgar si una medida es "normal".
 */
public record MeasureRequest(

        // @Digits replica precision = 5, scale = 2 de la columna: sin él, la BD redondearía
        // los decimales que sobran sin avisar.
        @DecimalMin(value = "20.0", message = "El peso debe ser al menos 20 kg")
        @DecimalMax(value = "400.0", message = "El peso no puede superar los 400 kg")
        @Digits(integer = 3, fraction = 2, message = "El peso admite como máximo 2 decimales")
        BigDecimal weightKg,

        @DecimalMin(value = "10.0", message = "El bíceps debe medir al menos 10 cm")
        @DecimalMax(value = "100.0", message = "El bíceps no puede superar los 100 cm")
        @Digits(integer = 3, fraction = 2, message = "El bíceps admite como máximo 2 decimales")
        BigDecimal bicepsCm,

        @DecimalMin(value = "30.0", message = "La cintura debe medir al menos 30 cm")
        @DecimalMax(value = "300.0", message = "La cintura no puede superar los 300 cm")
        @Digits(integer = 3, fraction = 2, message = "La cintura admite como máximo 2 decimales")
        BigDecimal waistCm,

        @DecimalMin(value = "30.0", message = "La cadera debe medir al menos 30 cm")
        @DecimalMax(value = "300.0", message = "La cadera no puede superar los 300 cm")
        @Digits(integer = 3, fraction = 2, message = "La cadera admite como máximo 2 decimales")
        BigDecimal hipCm,

        @DecimalMin(value = "30.0", message = "El pecho debe medir al menos 30 cm")
        @DecimalMax(value = "300.0", message = "El pecho no puede superar los 300 cm")
        @Digits(integer = 3, fraction = 2, message = "El pecho admite como máximo 2 decimales")
        BigDecimal chestCm,

        @DecimalMin(value = "15.0", message = "El cuello debe medir al menos 15 cm")
        @DecimalMax(value = "100.0", message = "El cuello no puede superar los 100 cm")
        @Digits(integer = 3, fraction = 2, message = "El cuello admite como máximo 2 decimales")
        BigDecimal neckCm,

        @DecimalMin(value = "15.0", message = "El muslo debe medir al menos 15 cm")
        @DecimalMax(value = "150.0", message = "El muslo no puede superar los 150 cm")
        @Digits(integer = 3, fraction = 2, message = "El muslo admite como máximo 2 decimales")
        BigDecimal thighCm,

        // Opcional: si no viene, el servicio pone la hora actual. Es hora de España, sin zona:
        // "ahora" lo decide el reloj de ClockConfig (docs/setup-prod.md § 6).
        // lenient = FALSE: rechaza (400) una fecha UTC como "...T10:00:00Z" (toISOString() de JavaScript).
        // Por defecto Jackson descarta la Z y se guardaría 1 o 2 horas antes sin avisar.
        @JsonFormat(lenient = OptBoolean.FALSE)
        @PastOrPresent(message = "La fecha de la medida no puede ser futura")
        LocalDateTime measuredAt
) {
}
