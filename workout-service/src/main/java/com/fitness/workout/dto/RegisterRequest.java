package com.fitness.workout.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Datos para registrar un usuario nuevo (POST /auth/register).
 *
 * Recibe la contraseña en claro: solo vive en memoria durante la petición.
 * El servicio la convierte en hash con el PasswordEncoder antes de guardarla.
 */
public record RegisterRequest(

        // @Email solo comprueba el formato; @NotBlank es necesario porque @Email acepta null.
        // max = 255 para que coincida con VARCHAR(255) y falle con 400 en vez de con error de BD.
        @NotBlank(message = "El email es obligatorio")
        @Email(message = "El email no tiene un formato válido")
        @Size(max = 255, message = "El email no puede superar los 255 caracteres")
        String email,

        // BCrypt solo usa los primeros 72 BYTES de la contraseña y Spring Security rechaza las
        // más largas, así que se limita aquí para devolver un 400 claro.
        @NotBlank(message = "La contraseña es obligatoria")
        @Size(min = 8, max = 72, message = "La contraseña debe tener entre 8 y 72 caracteres")
        String password,

        @NotBlank(message = "El nombre visible es obligatorio")
        @Size(max = 255, message = "El nombre visible no puede superar los 255 caracteres")
        String displayName,

        // Lo comprueba InviteCodeValidator (403 si no coincide). max = 255: nadie necesita más y
        // evita procesar cuerpos enormes.
        @NotBlank(message = "El código de invitación es obligatorio")
        @Size(max = 255, message = "El código de invitación no puede superar los 255 caracteres")
        String inviteCode
) {
}
