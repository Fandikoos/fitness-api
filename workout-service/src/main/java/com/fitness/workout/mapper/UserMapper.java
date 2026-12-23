package com.fitness.workout.mapper;

import com.fitness.workout.dto.RegisterRequest;
import com.fitness.workout.dto.UserResponse;
import com.fitness.workout.entity.UserEntity;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import java.util.List;

/**
 * Mapper de MapStruct para convertir entre UserEntity y sus DTOs.
 *
 * UserResponse no tiene passwordHash, así que MapStruct simplemente no lo copia:
 * el hash nunca puede "colarse" en la respuesta.
 */
@Mapper(componentModel = "spring")
public interface UserMapper {

    UserResponse toResponse(UserEntity entity);

    // Solo se copia displayName; el resto lo decide el servicio, no el cliente:
    // - id: lo genera la BD (GenerationType.IDENTITY)
    // - createdAt: lo establece el @PrePersist de la entidad
    // - email: el servicio lo normaliza (EmailUtils) antes de comprobar duplicados y guardar
    // - passwordHash: el servicio lo calcula con el PasswordEncoder. RegisterRequest trae
    //   "password" (en claro) y la entidad "passwordHash": como los nombres no coinciden,
    //   MapStruct no los mapearía, pero lo ignoramos explícitamente para dejarlo claro.
    // - role: lo asigna el servicio (siempre USER). Si viniera del request, cualquiera
    //   podría registrarse como ADMIN.
    // - heightCm: no se pide en el registro; el usuario la indicará después
    @Mapping(target = "heightCm", ignore = true)
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "email", ignore = true)
    @Mapping(target = "passwordHash", ignore = true)
    @Mapping(target = "role", ignore = true)
    UserEntity toEntity(RegisterRequest request);

    // MapStruct reutiliza toResponse() internamente para mapear cada elemento de la lista.
    List<UserResponse> toResponseList(List<UserEntity> entities);
}
