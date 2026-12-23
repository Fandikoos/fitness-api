package com.fitness.workout.controller;

import com.fitness.workout.config.ApiConfig;
import com.fitness.workout.dto.MeasureRequest;
import com.fitness.workout.dto.MeasureResponse;
import com.fitness.workout.service.MeasureService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.AllArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

@Tag(name = "Measures", description = "Medidas corporales del usuario autenticado. "
        + "Una medida de otro usuario responde 404, igual que una inexistente.")
@RestController
@RequestMapping(ApiConfig.API_BASE_URL + "measures")
@AllArgsConstructor
public class MeasureController {

    private final MeasureService measureService;

    @Operation(summary = "Registrar medidas corporales",
            description = "Todas las medidas son opcionales, pero hay que indicar al menos una. "
                    + "Sin measuredAt se usa la hora actual de España.")
    @ApiResponse(responseCode = "201", description = "Medidas registradas correctamente")
    @ApiResponse(responseCode = "400", description = "Alguna medida fuera de rango, o fecha futura o con zona horaria")
    @ApiResponse(responseCode = "422", description = "No se ha indicado ninguna medida o la fecha es anterior al año 2000")
    @PostMapping
    public ResponseEntity<MeasureResponse> create(@Valid @RequestBody MeasureRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(measureService.create(request));
    }

    @Operation(summary = "Listar medidas entre dos fechas",
            description = "Ambos días incluidos, de la más antigua a la más reciente")
    @ApiResponse(responseCode = "200", description = "Medidas del usuario en el rango de fechas indicado")
    @ApiResponse(responseCode = "400", description = "Falta alguna fecha o su formato es inválido (se espera yyyy-MM-dd)")
    @ApiResponse(responseCode = "422", description = "from es posterior a to, o alguna fecha está fuera de 2000-2100")
    @GetMapping
    public ResponseEntity<List<MeasureResponse>> findByDateRange(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ResponseEntity.ok(measureService.getByDateRange(from, to));
    }

    @Operation(summary = "Actualizar un registro de medidas",
            description = "Reemplaza el registro completo: una medida que no se envía queda vacía. "
                    + "Sin measuredAt se conserva la fecha original.")
    @ApiResponse(responseCode = "200", description = "Medidas actualizadas correctamente")
    @ApiResponse(responseCode = "400", description = "Alguna medida fuera de rango, o fecha futura o con zona horaria")
    @ApiResponse(responseCode = "404", description = "Medida no encontrada o de otro usuario")
    @ApiResponse(responseCode = "422", description = "No se ha indicado ninguna medida o la fecha es anterior al año 2000")
    @PutMapping("/{id}")
    public ResponseEntity<MeasureResponse> update(@PathVariable Long id,
                                                  @Valid @RequestBody MeasureRequest request) {
        return ResponseEntity.ok(measureService.update(id, request));
    }

    @Operation(summary = "Eliminar un registro de medidas")
    @ApiResponse(responseCode = "204", description = "Medida eliminada")
    @ApiResponse(responseCode = "404", description = "Medida no encontrada o de otro usuario")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteById(@PathVariable Long id) {
        measureService.delete(id);
        return ResponseEntity.noContent().build();
    }
}
