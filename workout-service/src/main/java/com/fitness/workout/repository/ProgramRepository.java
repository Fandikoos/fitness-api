package com.fitness.workout.repository;

import com.fitness.workout.entity.ProgramEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * Repositorio para acceder a los programas de entrenamiento en la BD.
 *
 * JpaRepository ya proporciona CRUD completo (save, findById, findAll, delete...).
 * Los métodos extra usan "derived queries": Spring Data genera el SQL automáticamente
 * a partir del nombre del método.
 *
 * Todas las consultas que usa el servicio filtran por userId (el dueño): así la BD solo
 * devuelve lo del usuario actual y no dependemos de comprobarlo después en Java (evita BOLA).
 * "UserId" navega la relación: user.id → WHERE p.user_id = ?
 */
@Repository
public interface ProgramRepository extends JpaRepository<ProgramEntity, Long> {

    // Programa por id SOLO si es del usuario. Vacío tanto si no existe como si es de otro
    // → el servicio responde 404 en ambos casos sin revelar que existe.
    Optional<ProgramEntity> findByIdAndUserId(Long id, Long userId);

    List<ProgramEntity> findAllByUserId(Long userId);

    boolean existsByIdAndUserId(Long id, Long userId);

    // Programa activo del usuario: la regla "solo uno activo" es por usuario, no global.
    Optional<ProgramEntity> findByUserIdAndActiveTrue(Long userId);
}
