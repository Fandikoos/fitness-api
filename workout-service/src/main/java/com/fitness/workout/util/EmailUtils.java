package com.fitness.workout.util;

import java.util.Locale;

/**
 * Normalización de emails.
 *
 * Se usa en dos sitios que deben comportarse igual:
 * - Registro (AuthService): el email se guarda ya normalizado.
 * - Login (UserDetailsService): el email recibido se normaliza antes de buscarlo.
 * Si solo se hiciera en uno de los dos, "Dani@a.com" no encontraría a "dani@a.com".
 * Centralizarlo aquí evita que las dos reglas se desincronicen.
 */
public final class EmailUtils {

    private EmailUtils() {
        throw new UnsupportedOperationException("Utility class");
    }

    // Locale.ROOT: toLowerCase() sin locale usa el del sistema, y en algunos (ej. turco)
    // la "I" pasa a "ı" (sin punto), lo que rompería la comparación de emails.
    public static String normalize(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }
}
