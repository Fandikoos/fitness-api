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
 * Puente entre Spring Security y nuestra tabla de usuarios.
 *
 * Durante el login (HTTP Basic), DaoAuthenticationProvider llama a loadUserByUsername()
 * con el "username" de la cabecera Authorization (en nuestro caso, el email) y después
 * compara la contraseña con PasswordEncoder.matches() contra getPassword() del resultado.
 * Esta clase solo se encarga de ENCONTRAR al usuario; la comprobación de la contraseña
 * la hace Spring.
 *
 * Al existir un bean UserDetailsService, Spring Boot deja de crear el usuario en memoria
 * por defecto (el "user" con contraseña generada que salía en el log).
 *
 * Vive en el paquete security/ y no en service/ porque es una pieza de integración con
 * el framework, no lógica de negocio que expongan los controllers.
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

        // UsernameNotFoundException NO llega al cliente con este mensaje: Spring la convierte
        // en un 401 genérico (igual que una contraseña incorrecta) para no revelar qué
        // emails existen. El mensaje solo sirve para depurar.
        return userRepository.findByEmail(email)
                .map(SecurityUser::new)
                .orElseThrow(() -> new UsernameNotFoundException("Usuario no encontrado"));
    }
}
