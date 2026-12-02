package com.fitness.workout.security;

import com.fitness.workout.repository.UserRepository;
import com.fitness.workout.util.EmailUtils;
import lombok.AllArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Puente entre Spring Security y nuestra tabla de usuarios. Solo interviene en el login:
 * ENCUENTRA al usuario por email; la contraseña la compara DaoAuthenticationProvider.
 * Recorrido completo: docs/spring-security.md § 9.
 *
 * Al existir este bean, Spring Boot deja de crear el usuario en memoria por defecto.
 * Está en security/ y no en service/ porque integra con el framework, no es lógica de negocio.
 */
@Service
@AllArgsConstructor
public class UserDetailsServiceImpl implements UserDetailsService {

    private final UserRepository userRepository;

    @Override
    @Transactional(readOnly = true)
    @NonNull
    public UserDetails loadUserByUsername(@NonNull String username) throws UsernameNotFoundException {
        // Misma normalización que en el registro: "Dani@A.com" encuentra a "dani@a.com".
        String email = EmailUtils.normalize(username);

        // Spring la convierte en BadCredentialsException (mismo 401 que contraseña incorrecta):
        // este mensaje nunca llega al cliente, solo sirve para depurar.
        return userRepository.findByEmail(email)
                .map(SecurityUser::new)
                .orElseThrow(() -> new UsernameNotFoundException("Usuario no encontrado"));
    }
}
