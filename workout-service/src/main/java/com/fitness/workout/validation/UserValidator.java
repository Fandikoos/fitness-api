package com.fitness.workout.validation;

import com.fitness.workout.exception.ConflictException;
import com.fitness.workout.repository.UserRepository;
import lombok.AllArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Centraliza las validaciones de negocio del dominio User.
 *
 * Igual que RoutineValidator: el servicio orquesta el flujo y el validador
 * garantiza las reglas (SRP), lo que permite testear cada regla por separado.
 *
 * @Component lo registra como bean de Spring para poder inyectarlo en AuthServiceImpl.
 */
@Component
@AllArgsConstructor
public class UserValidator {

    private final UserRepository userRepository;

    /**
     * Valida las reglas de negocio al registrar un usuario.
     *
     * @param normalizedEmail email ya pasado por EmailUtils.normalize(). Se recibe normalizado
     *                        para que la comprobación use exactamente el valor que se guardará.
     */
    public void validateForRegister(String normalizedEmail) {
        validateEmailNotTaken(normalizedEmail);
    }

    /**
     * Comprueba que el email no esté registrado ya.
     *
     * Lanza ConflictException (→ 409) porque choca con un recurso existente.
     *
     * Nota: entre este check y el INSERT, otra petición simultánea podría registrar el mismo
     * email (condición de carrera). En ese caso la constraint uk_users_email de la BD lo frena
     * con DataIntegrityViolationException, que GlobalExceptionHandler también traduce a 409.
     * El check da un mensaje claro en el caso normal; la constraint es la garantía real.
     */
    private void validateEmailNotTaken(String normalizedEmail) {
        if (userRepository.existsByEmail(normalizedEmail)) {
            throw new ConflictException("Ya existe un usuario registrado con el email: " + normalizedEmail);
        }
    }
}
