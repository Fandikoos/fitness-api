package com.fitness.workout.mapper;

import com.fitness.workout.dto.MeasureRequest;
import com.fitness.workout.dto.MeasureResponse;
import com.fitness.workout.entity.MeasureEntity;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.NullValuePropertyMappingStrategy;

import java.util.List;

/**
 * Mapper de MapStruct para las medidas corporales.
 */
@Mapper(componentModel = "spring")
public interface MeasureMapper {

    MeasureResponse toResponse(MeasureEntity entity);

    // id: lo genera la BD
    @Mapping(target = "id", ignore = true)
    // user: el dueño lo pone el servicio a partir del JWT, nunca viene del request
    @Mapping(target = "user", ignore = true)
    MeasureEntity toEntity(MeasureRequest request);

    // Para el PUT: modifica la entidad ya cargada y el dirty checking genera el UPDATE.
    // Una medida a null se borra, porque PUT reemplaza el registro completo.
    @Mapping(target = "id", ignore = true)
    // user: una medida no cambia de dueño
    @Mapping(target = "user", ignore = true)
    // measuredAt es NOT NULL: si no viene, IGNORE conserva la fecha original en vez de pisarla con null
    @Mapping(target = "measuredAt", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    void updateEntity(MeasureRequest request, @MappingTarget MeasureEntity entity);

    // MapStruct reutiliza toResponse() internamente para mapear cada elemento de la lista.
    List<MeasureResponse> toResponseList(List<MeasureEntity> entities);
}
