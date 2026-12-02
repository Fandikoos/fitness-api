package com.fitness.workout.service;

import com.fitness.workout.dto.LoginRequest;
import com.fitness.workout.dto.LoginResponse;
import com.fitness.workout.dto.RegisterRequest;
import com.fitness.workout.dto.UserResponse;

/**
 * Operaciones de autenticación y alta de usuarios.
 */
public interface AuthService {

    /**
     * Registra un usuario nuevo con rol USER.
     *
     * @throws com.fitness.workout.exception.ConflictException si el email ya está registrado
     */
    UserResponse register(RegisterRequest request);

    /**
     * Comprueba email + contraseña y, si son correctos, emite un JWT.
     *
     * @throws org.springframework.security.authentication.BadCredentialsException si el email
     *         no existe o la contraseña no coincide (mismo error en ambos casos, a propósito)
     */
    LoginResponse login(LoginRequest request);
}
