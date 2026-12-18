package com.fitness.workout.validation;

import com.fitness.workout.config.AuthProperties;
import com.fitness.workout.exception.InvalidInviteCodeException;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Comprueba el código de invitación del registro contra app.auth.invite-code.
 * Solo quien lo conoce puede crear cuenta: es la defensa contra el registro masivo de bots
 * (docs/spring-security.md § 12).
 */
@Component
public class InviteCodeValidator {

    private final byte[] expectedCode;

    public InviteCodeValidator(AuthProperties properties) {
        this.expectedCode = properties.inviteCode().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Lanza InvalidInviteCodeException (→ 403) si el código no coincide.
     *
     * MessageDigest.isEqual compara en tiempo constante: equals() sale en el primer carácter distinto
     * y, midiendo tiempos, en teoría se podría adivinar el código carácter a carácter.
     */
    public void validate(String inviteCode) {
        byte[] received = inviteCode.getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expectedCode, received)) {
            throw new InvalidInviteCodeException("Código de invitación no válido");
        }
    }
}
