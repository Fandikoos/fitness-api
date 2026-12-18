package com.fitness.workout.validation;

import com.fitness.workout.config.AuthProperties;
import com.fitness.workout.exception.InvalidInviteCodeException;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests unitarios de InviteCodeValidator: sin Spring, con AuthProperties creadas a mano.
 */
class InviteCodeValidatorTest {

    private final InviteCodeValidator validator = new InviteCodeValidator(
            new AuthProperties("código-secreto", new AuthProperties.RateLimit(10, Duration.ofMinutes(1))));

    @Test
    void should_notThrow_when_codeMatches() {
        // Con tilde a propósito: se compara byte a byte en UTF-8, en ambos lados igual.
        assertThatCode(() -> validator.validate("código-secreto")).doesNotThrowAnyException();
    }

    @Test
    void should_throw_when_codeIsDifferent() {
        assertThatThrownBy(() -> validator.validate("codigo-secreto"))
                .isInstanceOf(InvalidInviteCodeException.class)
                .hasMessage("Código de invitación no válido");
    }

    @Test
    void should_throw_when_codeIsPrefixOfExpected() {
        // Mismo comienzo pero más corto: comparar solo hasta la longitud recibida sería un fallo grave.
        assertThatThrownBy(() -> validator.validate("código"))
                .isInstanceOf(InvalidInviteCodeException.class);
    }

    @Test
    void should_throw_when_caseIsDifferent() {
        assertThatThrownBy(() -> validator.validate("CÓDIGO-SECRETO"))
                .isInstanceOf(InvalidInviteCodeException.class);
    }
}
