package com.fitness.workout.service;

import com.fitness.workout.dto.RegisterRequest;
import com.fitness.workout.dto.UserResponse;

/**
 * Operaciones de autenticación y alta de usuarios.
 *
 * El login NO está aquí: con HTTP Basic lo resuelve Spring Security en su cadena de
 * filtros usando UserDetailsServiceImpl + PasswordEncoder, sin pasar por un controller.
 * Cuando llegue JWT (siguiente tarjeta) se añadirá aquí un método login().
 */
public interface AuthService {

    /**
     * Registra un usuario nuevo con rol USER.
     *
     * @throws com.fitness.workout.exception.ConflictException si el email ya está registrado
     */
    UserResponse register(RegisterRequest request);
}
