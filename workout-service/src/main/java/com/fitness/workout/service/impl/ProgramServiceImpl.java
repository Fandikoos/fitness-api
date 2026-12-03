package com.fitness.workout.service.impl;

import com.fitness.workout.dto.ProgramRequest;
import com.fitness.workout.dto.ProgramResponse;
import com.fitness.workout.entity.ProgramEntity;
import com.fitness.workout.exception.EntityNotFoundException;
import com.fitness.workout.mapper.ProgramMapper;
import com.fitness.workout.repository.ProgramRepository;
import com.fitness.workout.repository.UserRepository;
import com.fitness.workout.security.CurrentUser;
import com.fitness.workout.service.ProgramService;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * Implementación del servicio de programas de entrenamiento.
 *
 * @Service marca esta clase como un bean de la capa de servicio.
 * Spring lo detecta automáticamente y lo registra en el contexto de la app.
 *
 * @Transactional a nivel de clase hace que todos los métodos públicos
 * se ejecuten dentro de una transacción de BD. Si algo falla, se hace rollback
 * automático y la BD queda en un estado consistente.
 *
 * Todas las operaciones trabajan solo sobre los programas del usuario actual (CurrentUser).
 * Un programa de otro usuario se trata como inexistente → 404 con el mismo mensaje,
 * para no confirmar a un atacante que ese id existe (BOLA, OWASP API1).
 */
@Slf4j
@Service
@Transactional
@AllArgsConstructor
public class ProgramServiceImpl implements ProgramService {

    private final ProgramRepository programRepository;
    private final ProgramMapper programMapper;
    private final UserRepository userRepository;
    private final CurrentUser currentUser;

    @Override
    public ProgramResponse create(ProgramRequest request) {
        ProgramEntity program = programMapper.toEntity(request);

        // El dueño sale del JWT, nunca del request (el cliente podría mandar otro id).
        // getReferenceById devuelve un proxy sin hacer SELECT: para la FK solo hace falta el id.
        program.setUser(userRepository.getReferenceById(currentUser.idUser()));

        // Si el request no envía "active", el campo queda en false por defecto
        // gracias al @Builder.Default de la entidad.
        if (request.active() != null) {
            if (Boolean.TRUE.equals(request.active())) {
                // Si se activa un programa, desactivamos los demás activos
                deactivePossiblePrograms();
            }
            program.setActive(request.active());
        }

        ProgramEntity saved = programRepository.save(program);
        return programMapper.toResponse(saved);
    }

    // readOnly = true optimiza la transacción: Hibernate no necesita
    // comprobar cambios (dirty checking) al final, mejorando el rendimiento.
    @Override
    @Transactional(readOnly = true)
    public ProgramResponse findById(Long id) {
        return programMapper.toResponse(findOwnedProgram(id));
    }

    @Override
    @Transactional(readOnly = true)
    public List<ProgramResponse> findAll() {
        return programMapper.toResponseList(programRepository.findAllByUserId(currentUser.idUser()));
    }

    @Override
    public ProgramResponse update(Long id, ProgramRequest request) {
        ProgramEntity program = findOwnedProgram(id);

        // Actualizamos los campos simples del programa
        program.setName(request.name());
        program.setDescription(request.description());

        if (request.active() != null) {
            if (Boolean.TRUE.equals(request.active())) {
                // Si se activa un programa, desactivamos los demás activos
                deactivePossiblePrograms();
            }
            program.setActive(request.active());
        }

        // No necesitamos llamar a save() explícitamente: como la entidad está
        // "managed" (cargada dentro de la transacción), JPA detecta los cambios
        // automáticamente al final de la transacción (dirty checking).
        return programMapper.toResponse(program);
    }

    @Override
    @Transactional(readOnly = true)
    public ProgramResponse findActive() {
        Optional<ProgramEntity> activeProgram = programRepository.findByUserIdAndActiveTrue(currentUser.idUser());
        log.info("Program active with id: {}", activeProgram.isPresent() ? activeProgram.get().getId() : "No hay programa activo");
        return activeProgram.map(programMapper::toResponse).orElse(null);
    }

    @Override
    public void delete(Long id) {
        if (!programRepository.existsByIdAndUserId(id, currentUser.idUser())) {
            throw new EntityNotFoundException(
                    "No se encontró el programa con id: " + id);
        }
        // deleteById borra el programa y, gracias a cascade ALL,
        // también todas sus rutinas, ejercicios y series.
        programRepository.deleteById(id);
    }

    /**
     * Busca un programa del usuario actual o lanza 404. Mismo mensaje si no existe
     * o si es de otro usuario: desde fuera no se pueden distinguir.
     */
    private ProgramEntity findOwnedProgram(Long id) {
        return programRepository.findByIdAndUserId(id, currentUser.idUser())
                .orElseThrow(() -> new EntityNotFoundException(
                        "No se encontró el programa con id: " + id));
    }

    // Solo desactiva el programa activo del usuario actual: activar el tuyo no toca el de otros.
    private void deactivePossiblePrograms() {
        Optional<ProgramEntity> activePrograms = programRepository.findByUserIdAndActiveTrue(currentUser.idUser());
        if (activePrograms.isEmpty()) {
            log.debug("No hay programas activos, no es necesario desactivar ninguno");
            return;
        }

        activePrograms.ifPresent(program -> {
            program.setActive(false);
            log.debug("Programa con id {} desactivado", program.getId());
        });
    }
}
