package com.fitness.workout.service.impl;

import com.fitness.workout.dto.MeasureRequest;
import com.fitness.workout.dto.MeasureResponse;
import com.fitness.workout.entity.MeasureEntity;
import com.fitness.workout.exception.EntityNotFoundException;
import com.fitness.workout.mapper.MeasureMapper;
import com.fitness.workout.repository.MeasureRepository;
import com.fitness.workout.repository.UserRepository;
import com.fitness.workout.security.CurrentUser;
import com.fitness.workout.service.MeasureService;
import com.fitness.workout.validation.MeasureValidator;
import lombok.AllArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Service
@AllArgsConstructor
@Transactional
public class MeasureServiceImpl implements MeasureService {

    private final MeasureRepository measureRepository;
    private final MeasureMapper measureMapper;
    private final MeasureValidator measureValidator;
    private final UserRepository userRepository;
    private final CurrentUser currentUser;
    private final Clock clock;
    private final ZoneId businessZone;

    @Override
    public MeasureResponse create(MeasureRequest measureRequest) {
        measureValidator.validateRequest(measureRequest);

        MeasureEntity measure = measureMapper.toEntity(measureRequest);
        // La fecha la pone siempre el servidor, nunca el cliente.
        // Hora de España aunque el servidor vaya en UTC. Sin fracciones: basta con el segundo.
        measure.setMeasuredAt(LocalDateTime.now(clock.withZone(businessZone)).truncatedTo(ChronoUnit.SECONDS));
        // El dueño sale del JWT. getReferenceById: proxy sin SELECT, para la FK basta el id.
        measure.setUser(userRepository.getReferenceById(currentUser.idUser()));

        return measureMapper.toResponse(measureRepository.save(measure));
    }

    @Override
    @Transactional(readOnly = true)
    public List<MeasureResponse> getByDateRange(LocalDate from, LocalDate to) {
        // Antes de plusDays: con una fecha extrema, sumar un día se desbordaría (500).
        measureValidator.validateDateRange(from, to);

        List<MeasureEntity> measures = measureRepository.findByUserIdInRange(
                currentUser.idUser(), from.atStartOfDay(), to.plusDays(1).atStartOfDay());
        return measureMapper.toResponseList(measures);
    }

    @Override
    public MeasureResponse update(Long id, MeasureRequest measureRequest) {
        // Primero el dueño (404) y luego la regla de negocio (422), como en el resto de servicios.
        MeasureEntity measure = findOwnMeasure(id);
        measureValidator.validateRequest(measureRequest);

        // Sin save(): la entidad está gestionada y el dirty checking lanza el UPDATE al hacer commit
        // (docs/hibernate-jpa.md, "Dirty checking").
        measureMapper.updateEntity(measureRequest, measure);
        return measureMapper.toResponse(measure);
    }

    @Override
    public void delete(Long id) {
        measureRepository.delete(findOwnMeasure(id));
    }

    // Vacío tanto si no existe como si es de otro usuario → mismo 404, no revela nada.
    private MeasureEntity findOwnMeasure(Long id) {
        return measureRepository.findByIdAndUserId(id, currentUser.idUser())
                .orElseThrow(() -> new EntityNotFoundException("No se encontró la medida con id: " + id));
    }
}
