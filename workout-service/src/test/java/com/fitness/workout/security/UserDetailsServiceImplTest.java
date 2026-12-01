package com.fitness.workout.security;

import com.fitness.workout.entity.UserEntity;
import com.fitness.workout.enums.Role;
import com.fitness.workout.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/**
 * Tests unitarios para UserDetailsServiceImpl.
 *
 * Comprueban la "traducción" que ve Spring Security: username = email,
 * password = hash, authorities = ROLE_ + rol. Indirectamente prueban SecurityUser.
 */
@ExtendWith(MockitoExtension.class)
class UserDetailsServiceImplTest {

    @Mock
    private UserRepository userRepository;

    @InjectMocks
    private UserDetailsServiceImpl userDetailsService;

    @Test
    void should_returnSecurityUser_when_emailExists() {
        UserEntity user = UserEntity.builder()
                .id(1L)
                .email("dani@a.com")
                .passwordHash("{bcrypt}hash")
                .displayName("Dani")
                .role(Role.USER)
                .build();
        when(userRepository.findByEmail("dani@a.com")).thenReturn(Optional.of(user));

        UserDetails result = userDetailsService.loadUserByUsername("dani@a.com");

        assertThat(result).isInstanceOf(SecurityUser.class);
        assertThat(result.getUsername()).isEqualTo("dani@a.com");
        assertThat(result.getPassword()).isEqualTo("{bcrypt}hash");
        assertThat(result.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly("ROLE_USER");
        assertThat(((SecurityUser) result).getId()).isEqualTo(1L);
    }

    @Test
    void should_searchByNormalizedEmail_when_usernameHasUppercaseAndSpaces() {
        // El login debe normalizar igual que el registro; si no, "Dani@A.com" daría 401.
        UserEntity user = UserEntity.builder().email("dani@a.com").passwordHash("h").role(Role.USER).build();
        when(userRepository.findByEmail("dani@a.com")).thenReturn(Optional.of(user));

        UserDetails result = userDetailsService.loadUserByUsername("  Dani@A.com ");

        assertThat(result.getUsername()).isEqualTo("dani@a.com");
    }

    @Test
    void should_throwUsernameNotFoundException_when_emailDoesNotExist() {
        when(userRepository.findByEmail("nadie@a.com")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> userDetailsService.loadUserByUsername("nadie@a.com"))
                .isInstanceOf(UsernameNotFoundException.class);
    }
}
