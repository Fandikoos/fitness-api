package com.fitness.workout.validation;

import com.fitness.workout.dto.MeasureRequest;
import com.fitness.workout.exception.BusinessValidationException;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * Centraliza las validaciones de negocio de las medidas corporales.
 * Los rangos de cada medida los comprueba Bean Validation en MeasureRequest; aquí van las
 * reglas que afectan a varios campos y los límites de fechas.
 *
 * Lanza BusinessValidationException (→ 422) porque el error está en la propia petición.
 */
@Component
public class MeasureValidator {

    // Límites amplios: detectan años mal escritos (0026 en vez de 2026) y evitan fechas que
    // desbordan LocalDate o el DATETIME de MySQL (→ 500).
    static final LocalDate MIN_DATE = LocalDate.of(2000, 1, 1);
    static final LocalDate MAX_DATE = LocalDate.of(2100, 12, 31);

    /**
     * Valida las reglas de negocio al crear o actualizar un registro.
     */
    public void validateRequest(MeasureRequest request) {
        validateAtLeastOneMeasure(request);
        validateMeasuredAt(request.measuredAt());
    }

    /**
     * Valida el rango de fechas de una búsqueda.
     */
    public void validateDateRange(LocalDate from, LocalDate to) {
        if (from.isBefore(MIN_DATE) || to.isAfter(MAX_DATE)) {
            throw new BusinessValidationException(
                    "Las fechas deben estar entre " + MIN_DATE + " y " + MAX_DATE);
        }
        // Sin esto devolvería una lista vacía, como si el usuario no tuviera medidas.
        if (from.isAfter(to)) {
            throw new BusinessValidationException("La fecha 'from' no puede ser posterior a 'to'");
        }
    }

    // Dejar algunas medidas vacías es válido, pero un registro sin ninguna no aporta nada.
    private void validateAtLeastOneMeasure(MeasureRequest request) {
        boolean allEmpty = Stream.of(
                request.weightKg(), request.bicepsCm(), request.waistCm(), request.hipCm(),
                request.chestCm(), request.neckCm(), request.thighCm()
        ).allMatch(Objects::isNull);

        if (allEmpty) {
            throw new BusinessValidationException("Debes indicar al menos una medida");
        }
    }

    // El límite superior ya lo cubre @PastOrPresent. Null es válido: la fecha la pone el servicio.
    private void validateMeasuredAt(LocalDateTime measuredAt) {
        if (measuredAt != null && measuredAt.toLocalDate().isBefore(MIN_DATE)) {
            throw new BusinessValidationException("La fecha de la medida no puede ser anterior a " + MIN_DATE);
        }
    }
}
