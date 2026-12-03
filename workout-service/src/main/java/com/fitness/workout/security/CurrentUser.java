package com.fitness.workout.security;

import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * Da acceso al id del usuario autenticado en la petición en curso.
 * <p>
 * Los servicios lo inyectan en vez de recibir el userId por parámetro: las firmas no cambian
 * y en los tests basta con mockear {@link #idUser()}.
 */
// @Component: bean singleton, una sola instancia para toda la app. Por eso NO guarda estado
// (un campo idUser lo compartirían todas las peticiones a la vez): lee el usuario en cada llamada.
// Por qué y cómo funciona (ThreadLocal): docs/jwt.md § 8 "Leer el usuario actual".
@Component
public class CurrentUser {

    /**
     * Id del usuario autenticado (claim "sub" del JWT).
     *
     * @throws IllegalStateException si no hay usuario autenticado; indica un endpoint
     *                               sin proteger que llama a este método (error de programación).
     */
    public Long idUser() {
        // SecurityContextHolder guarda el contexto en un ThreadLocal: cada petición (hilo) ve
        // solo su propio usuario, que dejó ahí el BearerTokenAuthenticationFilter al validar el JWT.
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

        // En endpoints permitAll Spring mete un AnonymousAuthenticationToken ("anonymousUser"),
        // que cuenta como autenticado: hay que descartarlo a mano.
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            throw new IllegalStateException("No hay un usuario autenticado en la petición actual");
        }

        // getName() devuelve el "sub" del JWT, que es el id del usuario (ver JwtTokenProvider).
        // Se usa getName() y no el objeto Jwt para no acoplarse al tipo de token.
        return Long.valueOf(authentication.getName());
    }
}
