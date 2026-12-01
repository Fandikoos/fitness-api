package com.fitness.workout.security;

import com.fitness.workout.entity.UserEntity;
import org.jspecify.annotations.NonNull;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.List;

/**
 * Adaptador entre nuestro dominio ({@link UserEntity}) y Spring Security ({@link UserDetails}).
 *
 * Patrón Adapter: Spring Security solo sabe trabajar con {@code UserDetails}
 * (getUsername, getPassword, getAuthorities...). En vez de hacer que la entidad JPA
 * implemente esa interfaz (acoplando el dominio al framework), esta clase envuelve la
 * entidad y "traduce" sus datos al formato que espera Spring Security.
 *
 * Los métodos isAccountNonExpired, isAccountNonLocked, isCredentialsNonExpired e isEnabled
 * tienen implementación por defecto (true) en la interfaz, así que no se sobrescriben
 * mientras no tengamos bloqueo o desactivación de cuentas.
 */
public class SecurityUser implements UserDetails {

    private final UserEntity user;

    public SecurityUser(UserEntity user) {
        this.user = user;
    }

    // Spring Security llama "username" al identificador de login; en nuestro caso es el email.
    @Override
    @NonNull
    public String getUsername() {
        return user.getEmail();
    }

    // Devuelve el HASH. El PasswordEncoder (BCrypt) compara la contraseña recibida
    // contra este hash; nunca se compara texto en claro.
    @Override
    @NonNull
    public String getPassword() {
        return user.getPasswordHash();
    }

    // Spring Security representa permisos como "authorities". Por convención, un rol es una
    // authority con prefijo ROLE_: así hasRole("ADMIN") busca la authority "ROLE_ADMIN".
    @Override
    @NonNull
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name()));
    }

    // Id del usuario autenticado. Hará falta en "Asociar programas y sesiones a cada usuario"
    // para saber de quién son los datos, sin tener que volver a consultar la BD por email.
    public Long getId() {
        return user.getId();
    }
}
