package com.fitness.workout.repository;

import com.fitness.workout.entity.RoutineEntity;
import com.fitness.workout.enums.DayOfWeek;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * Repositorio para acceder a las rutinas en la BD.
 *
 * JpaRepository ya proporciona CRUD completo (save, findById, findAll, delete...).
 * Los métodos extra usan "derived queries": Spring Data genera el SQL automáticamente
 * a partir del nombre del método (ej. findByDayOfWeek → SELECT ... WHERE day_of_week = ?).
 *
 * Las rutinas no tienen user_id: heredan el dueño de su programa. "ProgramUserId" navega
 * routine.program.user.id y Spring Data genera el JOIN con programs (ver docs/hibernate-jpa.md).
 */
@Repository
public interface RoutineRepository extends JpaRepository<RoutineEntity, Long> {

    // Rutina por id SOLO si su programa es del usuario (vacío si no existe o es de otro → 404).
    Optional<RoutineEntity> findByIdAndProgramUserId(Long id, Long userId);

    List<RoutineEntity> findAllByProgramUserId(Long userId);

    List<RoutineEntity> findByProgramUserIdAndDayOfWeek(Long userId, DayOfWeek dayOfWeek);

    boolean existsByIdAndProgramUserId(Long id, Long userId);

    // Sin filtro de usuario: el servicio comprueba antes que el programa es suyo.
    Optional<RoutineEntity> findByProgramIdAndDayOfWeek(Long programId, DayOfWeek dayOfWeek);

    List<RoutineEntity> findByProgramId(Long programId);
}
