package com.fitness.workout.enums;

/**
 * Rol de un usuario en la aplicación.
 *
 * Spring Security lo convierte en una "authority" con el prefijo ROLE_
 * (ej. ROLE_USER), que es el formato que esperan hasRole("USER") y @PreAuthorize.
 * La conversión se hace en {@link com.fitness.workout.security.SecurityUser}.
 *
 * Se persiste como texto (EnumType.STRING), así que renombrar un valor
 * requiere una migración Flyway que actualice las filas existentes.
 */
public enum Role {
    ADMIN,
    USER
}
