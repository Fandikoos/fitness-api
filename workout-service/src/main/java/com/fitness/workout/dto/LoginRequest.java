package com.fitness.workout.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * Credenciales para obtener un token (POST /auth/login).
 *
 * Solo @NotBlank, sin repetir las reglas del registro: si el formato no encaja simplemente no
 * hay usuario y es el mismo 401 genérico, sin dar pistas sobre las cuentas.
 */
public record LoginRequest(

        @NotBlank(message = "El email es obligatorio")
        String email,

        @NotBlank(message = "La contraseña es obligatoria")
        String password
) {
}
