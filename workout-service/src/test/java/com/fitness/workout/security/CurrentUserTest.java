package com.fitness.workout.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests unitarios de CurrentUser: se rellena el SecurityContextHolder a mano, sin Spring.
 */
class CurrentUserTest {

    private final CurrentUser currentUser = new CurrentUser();

    // El contexto vive en un ThreadLocal: si no se limpia, el usuario de un test
    // se "colaría" en el siguiente que corra en el mismo hilo.
    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void should_returnUserId_when_authenticatedWithNumericSubject() {
        // TestingAuthenticationToken con authorities → isAuthenticated() = true; getName() = "42"
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("42", null, "ROLE_USER"));

        assertThat(currentUser.idUser()).isEqualTo(42L);
    }

    @Test
    void should_throwIllegalState_when_noAuthentication() {
        assertThatThrownBy(currentUser::idUser).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void should_throwIllegalState_when_anonymousUser() {
        // En endpoints permitAll Spring mete este token, que cuenta como "autenticado".
        SecurityContextHolder.getContext().setAuthentication(new AnonymousAuthenticationToken(
                "key", "anonymousUser", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")));

        assertThatThrownBy(currentUser::idUser).isInstanceOf(IllegalStateException.class);
    }
}
