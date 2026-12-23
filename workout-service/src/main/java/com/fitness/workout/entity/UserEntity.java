package com.fitness.workout.entity;

import com.fitness.workout.enums.Role;
import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Usuario registrado en la aplicación.
 *
 * Decisión de diseño: esta entidad NO implementa {@code UserDetails} de Spring Security.
 * El dominio no debe depender del framework de seguridad; la traducción la hace el
 * adaptador {@link com.fitness.workout.security.SecurityUser}, que envuelve esta entidad.
 * Así, si mañana cambiamos de mecanismo de autenticación (JWT, OAuth2...), la entidad
 * no se toca.
 */
@Entity
@Table(name = "users")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UserEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String email;

    // Hash BCrypt de la contraseña, nunca la contraseña en claro.
    @Column(nullable = false)
    private String passwordHash;

    // Nombre visible en la aplicación (ej. "Dani"), distinto del email de login.
    @Column(nullable = false)
    private String displayName;

    // EnumType.STRING guarda "USER"/"ADMIN" en la BD.
    @Column(nullable = false)
    @Enumerated(EnumType.STRING)
    private Role role;

    // Opcional: no se pide en el registro.
    @Column(precision = 5, scale = 2)
    private BigDecimal heightCm;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    // @PrePersist se ejecuta automáticamente justo antes del primer INSERT en la BD.
    // Así garantizamos que createdAt siempre se rellena sin depender del servicio.
    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
    }
}
