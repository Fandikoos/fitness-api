package com.fitness.workout.service.impl;

import com.fitness.workout.dto.RegisterRequest;
import com.fitness.workout.dto.UserResponse;
import com.fitness.workout.entity.UserEntity;
import com.fitness.workout.enums.Role;
import com.fitness.workout.exception.ConflictException;
import com.fitness.workout.mapper.UserMapper;
import com.fitness.workout.repository.UserRepository;
import com.fitness.workout.validation.UserValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Tests unitarios para AuthServiceImpl.
 *
 * Lo importante del registro no es el valor devuelto sino QUÉ se guarda: por eso
 * se usa un ArgumentCaptor para inspeccionar la entidad que llega a save() y comprobar
 * que el email va normalizado, la contraseña hasheada y el rol forzado a USER.
 */
@ExtendWith(MockitoExtension.class)
class AuthServiceImplTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private UserMapper userMapper;

    @Mock
    private UserValidator userValidator;

    // Se mockea el encoder: aquí no probamos BCrypt (eso es cosa de Spring), sino que el
    // servicio lo usa y guarda su resultado en vez de la contraseña en claro.
    @Mock
    private PasswordEncoder passwordEncoder;

    @InjectMocks
    private AuthServiceImpl authService;

    @Test
    void should_saveNormalizedEmailHashedPasswordAndUserRole_when_registering() {
        RegisterRequest request = new RegisterRequest("  Dani@A.com ", "12345678", "Dani");
        UserEntity mapped = UserEntity.builder().displayName("Dani").build();
        UserResponse expected = new UserResponse(1L, "dani@a.com", "Dani", Role.USER, LocalDateTime.now());

        when(userMapper.toEntity(request)).thenReturn(mapped);
        when(passwordEncoder.encode("12345678")).thenReturn("{bcrypt}hash");
        when(userRepository.save(any(UserEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(userMapper.toResponse(any(UserEntity.class))).thenReturn(expected);

        UserResponse result = authService.register(request);

        assertThat(result).isEqualTo(expected);

        ArgumentCaptor<UserEntity> captor = ArgumentCaptor.forClass(UserEntity.class);
        verify(userRepository).save(captor.capture());
        UserEntity saved = captor.getValue();
        assertThat(saved.getEmail()).isEqualTo("dani@a.com");
        assertThat(saved.getPasswordHash()).isEqualTo("{bcrypt}hash");
        assertThat(saved.getRole()).isEqualTo(Role.USER);
        assertThat(saved.getDisplayName()).isEqualTo("Dani");
    }

    @Test
    void should_validateWithNormalizedEmail_when_registering() {
        // El validador debe recibir el email ya normalizado: si recibiera el original,
        // "Dani@A.com" no detectaría que "dani@a.com" ya existe.
        RegisterRequest request = new RegisterRequest("Dani@A.com", "12345678", "Dani");
        when(userMapper.toEntity(request)).thenReturn(new UserEntity());
        when(userRepository.save(any(UserEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        authService.register(request);

        verify(userValidator).validateForRegister("dani@a.com");
    }

    @Test
    void should_throwConflictAndNotSave_when_emailAlreadyExists() {
        RegisterRequest request = new RegisterRequest("dani@a.com", "12345678", "Dani");
        doThrow(new ConflictException("Ya existe"))
                .when(userValidator).validateForRegister("dani@a.com");

        assertThatThrownBy(() -> authService.register(request))
                .isInstanceOf(ConflictException.class);

        // Si la validación falla no debe hashearse la contraseña ni tocar la BD.
        verify(passwordEncoder, never()).encode(any());
        verify(userRepository, never()).save(any());
    }
}
