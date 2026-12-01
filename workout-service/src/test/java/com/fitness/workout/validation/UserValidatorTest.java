package com.fitness.workout.validation;

import com.fitness.workout.exception.ConflictException;
import com.fitness.workout.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/**
 * Tests unitarios para UserValidator: cada regla de negocio probada de forma aislada.
 */
@ExtendWith(MockitoExtension.class)
class UserValidatorTest {

    @Mock
    private UserRepository userRepository;

    @InjectMocks
    private UserValidator userValidator;

    @Test
    void should_notThrow_when_emailIsAvailable() {
        when(userRepository.existsByEmail("dani@a.com")).thenReturn(false);

        assertThatCode(() -> userValidator.validateForRegister("dani@a.com"))
                .doesNotThrowAnyException();
    }

    @Test
    void should_throwConflictException_when_emailAlreadyRegistered() {
        when(userRepository.existsByEmail("dani@a.com")).thenReturn(true);

        assertThatThrownBy(() -> userValidator.validateForRegister("dani@a.com"))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("dani@a.com");
    }
}
