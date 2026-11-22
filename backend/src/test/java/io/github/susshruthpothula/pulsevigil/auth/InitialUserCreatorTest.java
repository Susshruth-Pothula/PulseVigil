package io.github.susshruthpothula.pulsevigil.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

class InitialUserCreatorTest {

    private final UserRepository users = mock(UserRepository.class);
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);

    @Test
    void createsTheFirstUserWithAHashedPassword() {
        when(users.count()).thenReturn(0L);
        when(users.save(any(User.class))).thenAnswer(call -> call.getArgument(0));

        new InitialUserCreator(users, encoder, "Admin", "first-password").run(null);

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(users).save(saved.capture());
        assertThat(saved.getValue().getUsername()).isEqualTo("admin");
        assertThat(saved.getValue().getRole()).isEqualTo(Role.ADMIN);
        assertThat(saved.getValue().getPasswordHash())
                .isNotEqualTo("first-password")
                .startsWith("$2a$");
        assertThat(encoder.matches("first-password", saved.getValue().getPasswordHash())).isTrue();
    }

    @Test
    void doesNothingWhenUsersAlreadyExist() {
        when(users.count()).thenReturn(1L);

        new InitialUserCreator(users, encoder, "admin", "first-password").run(null);

        verify(users, never()).save(any());
    }

    @Test
    void doesNothingWhenNoPasswordIsSet() {
        when(users.count()).thenReturn(0L);

        new InitialUserCreator(users, encoder, "admin", "").run(null);

        verify(users, never()).save(any());
    }

    @Test
    void refusesAShortPassword() {
        when(users.count()).thenReturn(0L);

        assertThatThrownBy(() -> new InitialUserCreator(users, encoder, "admin", "short").run(null))
                .isInstanceOf(IllegalStateException.class)
                // the error must not echo the password back into the logs
                .hasMessageNotContaining("short");
        verify(users, never()).save(any());
    }
}
