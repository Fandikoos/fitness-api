package com.fitness.workout.service;

import com.fitness.workout.dto.MeasureRequest;
import com.fitness.workout.dto.MeasureResponse;

import java.time.LocalDate;
import java.util.List;

public interface MeasureService {

    MeasureResponse create(MeasureRequest measureRequest);

    // Ambos días incluidos, de la medida más antigua a la más reciente.
    List<MeasureResponse> getByDateRange(LocalDate from, LocalDate to);

    MeasureResponse update(Long id, MeasureRequest measureRequest);

    void delete(Long id);
}
