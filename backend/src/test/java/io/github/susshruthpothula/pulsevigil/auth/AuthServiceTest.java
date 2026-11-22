package io.github.susshruthpothula.pulsevigil.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

class AuthServiceTest {

    // low BCrypt strength keeps the test fast
    private final BCryptPasswordEncoder encoder = spy(new BCryptPasswordEncoder(4));
    private final UserRepository users = mock(UserRepository.class);
    private final TokenService tokens = mock(TokenService.class);

    private AuthService service;
    private User admin;

    @BeforeEach
    void setUp() {
        service = new AuthService(users, encoder, tokens);
        admin = new User("admin", encoder.encode("correct-password"), Role.ADMIN);
        when(users.findByUsername("admin")).thenReturn(Optional.of(admin));
        when(users.findByUsername("nobody")).thenReturn(Optional.empty());
        Instant expiresAt = Instant.parse("2026-11-21T13:00:00Z");
        when(tokens.issue("admin", Role.ADMIN)).thenReturn(new TokenService.IssuedToken("signed.jwt.value", expiresAt));
    }

    @Test
    void correctPasswordReturnsAToken() {
        LoginResponse response = service.login(new LoginRequest("admin", "correct-password"));

        assertThat(response.token()).isEqualTo("signed.jwt.value");
        assertThat(response.tokenType()).isEqualTo("Bearer");
        assertThat(response.expiresAt()).isEqualTo(Instant.parse("2026-11-21T13:00:00Z"));
    }

    @Test
    void usernameIsMatchedIgnoringCaseAndSpaces() {
        LoginResponse response = service.login(new LoginRequest("  Admin ", "correct-password"));

        assertThat(response.token()).isEqualTo("signed.jwt.value");
    }

    @Test
    void wrongPasswordIsRejected() {
        assertThatThrownBy(() -> service.login(new LoginRequest("admin", "wrong-password")))
                .isInstanceOf(InvalidLoginException.class)
                .hasMessage("Invalid username or password");
        verify(tokens, never()).issue(anyString(), any());
    }

    @Test
    void unknownUserGetsTheSameErrorAndStillChecksAHash() {
        assertThatThrownBy(() -> service.login(new LoginRequest("nobody", "whatever")))
                .isInstanceOf(InvalidLoginException.class)
                .hasMessage("Invalid username or password");
        // the dummy hash check is what keeps the timing close to a wrong-password login
        verify(encoder).matches(eq("whatever"), anyString());
        verify(tokens, never()).issue(anyString(), any());
    }

    @Test
    void passwordLongerThanBcryptAllowsIsRejected() {
        String tooLong = "x".repeat(AuthService.MAX_PASSWORD_BYTES + 1);

        assertThatThrownBy(() -> service.login(new LoginRequest("admin", tooLong)))
                .isInstanceOf(InvalidLoginException.class);
    }

    @Test
    void tokenGetsTheUsersOwnRole() {
        User viewer = new User("watcher", encoder.encode("viewer-password"), Role.VIEWER);
        when(users.findByUsername("watcher")).thenReturn(Optional.of(viewer));
        when(tokens.issue("watcher", Role.VIEWER))
                .thenReturn(new TokenService.IssuedToken("viewer.jwt", Instant.parse("2026-11-21T13:00:00Z")));

        assertThat(service.login(new LoginRequest("watcher", "viewer-password")).token()).isEqualTo("viewer.jwt");
        verify(tokens).issue("watcher", Role.VIEWER);
    }
}
