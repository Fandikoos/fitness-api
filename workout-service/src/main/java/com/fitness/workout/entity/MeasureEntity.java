package com.fitness.workout.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "measures")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class MeasureEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // Todas las medidas son opcionales: el usuario apunta solo las que se haya tomado.
    // BigDecimal (y no double) porque DECIMAL es exacto y evita errores de redondeo al comparar.
    @Column(precision = 5, scale = 2)
    private BigDecimal weightKg;

    @Column(precision = 5, scale = 2)
    private BigDecimal bicepsCm;

    @Column(precision = 5, scale = 2)
    private BigDecimal waistCm;

    @Column(precision = 5, scale = 2)
    private BigDecimal hipCm;

    @Column(precision = 5, scale = 2)
    private BigDecimal chestCm;

    @Column(precision = 5, scale = 2)
    private BigDecimal neckCm;

    @Column(precision = 5, scale = 2)
    private BigDecimal thighCm;

    // Sin @PrePersist (a diferencia de createdAt): la fecha la pone el servicio en hora de España.
    // Aquí saldría en la zona de la JVM (UTC en prod); si falta, mejor que falle el NOT NULL.
    @Column(nullable = false)
    private LocalDateTime measuredAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", referencedColumnName = "id", nullable = false)
    private UserEntity user;
}
