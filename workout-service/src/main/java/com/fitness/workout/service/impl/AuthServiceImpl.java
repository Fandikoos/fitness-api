package com.fitness.workout.service.impl;

import com.fitness.workout.dto.RegisterRequest;
import com.fitness.workout.dto.UserResponse;
import com.fitness.workout.entity.UserEntity;
import com.fitness.workout.enums.Role;
import com.fitness.workout.mapper.UserMapper;
import com.fitness.workout.repository.UserRepository;
import com.fitness.workout.service.AuthService;
import com.fitness.workout.util.EmailUtils;
import com.fitness.workout.validation.UserValidator;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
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
    // El bean definido en SecurityConfig (DelegatingPasswordEncoder). Es el mismo que usa
    // Spring Security para comprobar el login, así encode() y matches() siempre coinciden.
    private final PasswordEncoder passwordEncoder;

    @Override
    public UserResponse register(RegisterRequest request) {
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
}
