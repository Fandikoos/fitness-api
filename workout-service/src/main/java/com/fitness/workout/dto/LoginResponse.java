package com.fitness.workout.dto;

import java.time.Instant;

/**
 * Respuesta del login.
 *
 * @param accessToken el JWT, que se envía como "Authorization: Bearer <accessToken>".
 * @param expiresAt   igual que el claim "exp"; así el front sabe cuándo caduca sin decodificar el token.
 */
public record LoginResponse(
        String accessToken,
        Instant expiresAt
) {
}
