package com.fitness.workout.repository;

import com.fitness.workout.entity.MeasureEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Repositorio de medidas corporales. Las consultas filtran por userId en la propia query,
 * así la BD solo devuelve las medidas del usuario actual (evita BOLA).
 */
@Repository
public interface MeasureRepository extends JpaRepository<MeasureEntity, Long> {

    // Medida por id SOLO si es del usuario (vacío si no existe o es de otro → 404).
    Optional<MeasureEntity> findByIdAndUserId(Long id, Long userId);

    // Rango semiabierto [from, to): con Between, el límite superior tendría que ser 23:59:59.999999.
    // @Query porque el nombre derivado equivalente sería ilegible. Usa el índice (user_id, measured_at).
    @Query("""
            SELECT m FROM MeasureEntity m
            WHERE m.user.id = :userId AND m.measuredAt >= :from AND m.measuredAt < :to
            ORDER BY m.measuredAt ASC
            """)
    List<MeasureEntity> findByUserIdInRange(Long userId, LocalDateTime from, LocalDateTime to);
}
