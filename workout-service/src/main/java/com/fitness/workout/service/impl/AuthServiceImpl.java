package com.fitness.workout.service.impl;

import com.fitness.workout.dto.LoginRequest;
import com.fitness.workout.dto.LoginResponse;
import com.fitness.workout.dto.RegisterRequest;
import com.fitness.workout.dto.UserResponse;
import com.fitness.workout.entity.UserEntity;
import com.fitness.workout.enums.Role;
import com.fitness.workout.mapper.UserMapper;
import com.fitness.workout.repository.UserRepository;
import com.fitness.workout.security.JwtTokenProvider;
import com.fitness.workout.security.SecurityUser;
import com.fitness.workout.service.AuthService;
import com.fitness.workout.util.EmailUtils;
import com.fitness.workout.validation.InviteCodeValidator;
import com.fitness.workout.validation.UserValidator;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Implementación del servicio de autenticación.
 */
@Slf4j
@Service
@Transactional
@AllArgsConstructor
public class AuthServiceImpl implements AuthService {

    private final UserRepository userRepository;
    private final UserMapper userMapper;
    private final UserValidator userValidator;
    private final InviteCodeValidator inviteCodeValidator;
    // El bean definido en SecurityConfig (DelegatingPasswordEncoder). Es el mismo que usa
    // Spring Security para comprobar el login, así encode() y matches() siempre coinciden.
    private final PasswordEncoder passwordEncoder;
    // El bean de SecurityConfig (ProviderManager + DaoAuthenticationProvider).
    private final AuthenticationManager authenticationManager;
    private final JwtTokenProvider jwtTokenProvider;

    @Override
    public UserResponse register(RegisterRequest request) {
        // Lo primero: sin código válido no se mira nada más. Si fuera después, un 409 "email ya
        // registrado" le diría a cualquiera qué emails tienen cuenta.
        inviteCodeValidator.validate(request.inviteCode());

        // Se normaliza una sola vez y se usa el mismo valor para validar y para guardar.
        String email = EmailUtils.normalize(request.email());
        userValidator.validateForRegister(email);

        // El mapper solo copia displayName; los campos sensibles los decide el servicio.
        UserEntity user = userMapper.toEntity(request);
        user.setEmail(email);
        // encode() genera una sal aleatoria y devuelve "{bcrypt}$2a$10$...".
        // La contraseña en claro no se guarda en ningún sitio.
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        // El registro por defecto es USER. Los ADMIN se crean via migración de flyway o scripts SQL directos.
        user.setRole(Role.USER);

        UserEntity saved = userRepository.save(user);
        // Se loguea el id y no el email: evita dejar datos personales en los logs.
        log.info("Usuario registrado con id {}", saved.getId());
        return userMapper.toResponse(saved);
    }

    // Flujo completo: docs/jwt.md § 6.
    @Override
    @Transactional(readOnly = true)
    public LoginResponse login(LoginRequest request) {
        // UserDetailsServiceImpl + BCrypt. Si falla lanza BadCredentialsException: no se captura,
        // la convierte en 401 el GlobalExceptionHandler (igual que ConflictException → 409).
        Authentication authentication = authenticationManager.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated(request.email(), request.password()));

        // El principal es el SecurityUser que devolvió UserDetailsServiceImpl.
        SecurityUser user = (SecurityUser) authentication.getPrincipal();

        if (user == null) {
            // Nunca debería pasar pero por si acaso: si el login es correcto pero el principal es null, algo raro pasa.
            log.error("Login correcto pero principal null");
            throw new IllegalStateException("Principal null tras login correcto");
        }

        Jwt jwt = jwtTokenProvider.generateToken(user);

        log.info("Login correcto del usuario con id {}", user.getId());
        return new LoginResponse(jwt.getTokenValue(), jwt.getExpiresAt());
    }
}
