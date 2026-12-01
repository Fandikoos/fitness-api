package com.fitness.workout.repository;

import com.fitness.workout.entity.UserEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/**
 * Repositorio de usuarios.
 */
@Repository
public interface UserRepository extends JpaRepository<UserEntity, Long> {

    // Lo usará el UserDetailsService para cargar el usuario durante el login.
    // Optional obliga a quien llama a tratar el caso "no existe" (→ UsernameNotFoundException).
    Optional<UserEntity> findByEmail(String email);

    // Para el registro: comprobar si el email ya está cogido (→ 409 Conflict).
    boolean existsByEmail(String email);
}
