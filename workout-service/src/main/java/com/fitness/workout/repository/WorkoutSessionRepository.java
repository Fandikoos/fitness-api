package com.fitness.workout.repository;

import com.fitness.workout.entity.WorkoutSessionEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * Repositorio de sesiones de entrenamiento.
 *
 * El dueño va en workout_sessions.user_id (no se hereda de la rutina: routine_id es nullable
 * con ON DELETE SET NULL). Las consultas que usa el servicio filtran por userId en la propia
 * query, así la BD solo devuelve las sesiones del usuario actual (evita BOLA).
 */
@Repository
public interface WorkoutSessionRepository extends JpaRepository<WorkoutSessionEntity, Long> {

    // Sesión por id SOLO si es del usuario (vacío si no existe o es de otro → 404).
    Optional<WorkoutSessionEntity> findByIdAndUserId(Long id, Long userId);

    boolean existsByIdAndUserId(Long id, Long userId);

    // Aprovecha el índice (user_id, session_date) creado en V10.
    List<WorkoutSessionEntity> findByUserIdAndSessionDateBetweenOrderBySessionDateDesc(
            Long userId, LocalDate startDate, LocalDate endDate);

    Optional<WorkoutSessionEntity> findFirstByUserIdAndRoutineIdOrderBySessionDateDesc(Long userId, Long routineId);

    // Usado por WorkoutSessionValidator: comprueba si ya existe una sesión para esa rutina ese día.
    // Sin filtro de usuario: el servicio ya ha comprobado que la rutina es suya, y una rutina
    // solo tiene sesiones de su dueño.
    boolean existsByRoutineIdAndSessionDate(Long routineId, LocalDate sessionDate);
}
