package com.fitness.workout.service.impl;

import com.fitness.workout.dto.LoginRequest;
import com.fitness.workout.dto.LoginResponse;
import com.fitness.workout.dto.RegisterRequest;
import com.fitness.workout.dto.UserResponse;
import com.fitness.workout.entity.UserEntity;
import com.fitness.workout.enums.Role;
import com.fitness.workout.exception.ConflictException;
import com.fitness.workout.exception.InvalidInviteCodeException;
import com.fitness.workout.mapper.UserMapper;
import com.fitness.workout.repository.UserRepository;
import com.fitness.workout.security.JwtTokenProvider;
import com.fitness.workout.security.SecurityUser;
import com.fitness.workout.validation.InviteCodeValidator;
import com.fitness.workout.validation.UserValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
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

    // Mock sin configurar = validate() no hace nada = código correcto. Su lógica se prueba en InviteCodeValidatorTest.
    @Mock
    private InviteCodeValidator inviteCodeValidator;

    // Se mockea el encoder: aquí no probamos BCrypt (eso es cosa de Spring), sino que el
    // servicio lo usa y guarda su resultado en vez de la contraseña en claro.
    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private AuthenticationManager authenticationManager;

    @Mock
    private JwtTokenProvider jwtTokenProvider;

    @InjectMocks
    private AuthServiceImpl authService;

    @Test
    void should_saveNormalizedEmailHashedPasswordAndUserRole_when_registering() {
        RegisterRequest request = new RegisterRequest("  Dani@A.com ", "12345678", "Dani", "codigo");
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
        RegisterRequest request = new RegisterRequest("Dani@A.com", "12345678", "Dani", "codigo");
        when(userMapper.toEntity(request)).thenReturn(new UserEntity());
        when(userRepository.save(any(UserEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        authService.register(request);

        verify(userValidator).validateForRegister("dani@a.com");
    }

    @Test
    void should_throwConflictAndNotSave_when_emailAlreadyExists() {
        RegisterRequest request = new RegisterRequest("dani@a.com", "12345678", "Dani", "codigo");
        doThrow(new ConflictException("Ya existe"))
                .when(userValidator).validateForRegister("dani@a.com");

        assertThatThrownBy(() -> authService.register(request))
                .isInstanceOf(ConflictException.class);

        // Si la validación falla no debe hashearse la contraseña ni tocar la BD.
        verify(passwordEncoder, never()).encode(any());
        verify(userRepository, never()).save(any());
    }

    @Test
    void should_throwAndNotCheckEmail_when_inviteCodeIsInvalid() {
        RegisterRequest request = new RegisterRequest("dani@a.com", "12345678", "Dani", "malo");
        doThrow(new InvalidInviteCodeException("Código de invitación no válido"))
                .when(inviteCodeValidator).validate("malo");

        assertThatThrownBy(() -> authService.register(request))
                .isInstanceOf(InvalidInviteCodeException.class);

        // El código va primero: sin él no se consulta si el email existe (un 409 lo revelaría) ni se guarda nada.
        verifyNoInteractions(userValidator, passwordEncoder, userRepository);
    }

    // =========================================================================
    // Login
    // =========================================================================

    @Test
    void should_returnTokenAndExpiration_when_credentialsAreValid() {
        SecurityUser user = new SecurityUser(UserEntity.builder().id(1L).email("dani@a.com").role(Role.USER).build());
        // authenticate() devuelve la Authentication ya verificada, con el SecurityUser como principal.
        when(authenticationManager.authenticate(any()))
                .thenReturn(UsernamePasswordAuthenticationToken.authenticated(user, null, user.getAuthorities()));
        Instant expiresAt = Instant.parse("2026-12-02T11:00:00Z");
        Jwt jwt = Jwt.withTokenValue("token.de.prueba")
                .header("alg", "HS256")
                .subject("1")
                .expiresAt(expiresAt)
                .build();
        when(jwtTokenProvider.generateToken(user)).thenReturn(jwt);

        LoginResponse result = authService.login(new LoginRequest("dani@a.com", "12345678"));

        assertThat(result.accessToken()).isEqualTo("token.de.prueba");
        assertThat(result.expiresAt()).isEqualTo(expiresAt);
    }

    @Test
    void should_throwBadCredentialsAndNotIssueToken_when_credentialsAreInvalid() {
        when(authenticationManager.authenticate(any()))
                .thenThrow(new BadCredentialsException("Bad credentials"));

        // El servicio NO captura la excepción: la traduce a 401 el GlobalExceptionHandler.
        assertThatThrownBy(() -> authService.login(new LoginRequest("dani@a.com", "incorrecta")))
                .isInstanceOf(BadCredentialsException.class);

        verify(jwtTokenProvider, never()).generateToken(any());
    }
}
