package com.fitness.workout.exception;

/**
 * El código de invitación del registro no es correcto → HTTP 403 Forbidden.
 *
 * 403 y no 401: no es un problema de credenciales de usuario (aún no existe), sino que el
 * servidor se niega a hacer la operación sin el permiso que da el código.
 */
public class InvalidInviteCodeException extends RuntimeException {
    public InvalidInviteCodeException(String message) {
        super(message);
    }
}
