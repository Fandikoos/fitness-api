package com.fitness.workout.dto;

import com.fitness.workout.enums.Role;

import java.time.LocalDateTime;

/**
 * Representación pública de un usuario.
 *
 * NO incluye passwordHash
 */
public record UserResponse(
        Long id,
        String email,
        String displayName,
        Role role,
        LocalDateTime createdAt
) {
}
