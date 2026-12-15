package io.github.susshruthpothula.pulsevigil.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.susshruthpothula.pulsevigil.common.ConflictException;
import java.sql.SQLException;
import java.util.List;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

class UserServiceTest {

    private static final String PASSWORD = "demo-password-123";

    private final UserRepository users = mock(UserRepository.class);
    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4);
    private final UserService service = new UserService(users, passwordEncoder);

    @BeforeEach
    void saveReturnsTheUser() {
        when(users.saveAndFlush(any(User.class))).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    void usernameIsTrimmedAndLowercased() {
        UserResponse created = service.create("admin", new CreateUserRequest("  Demo.User  ", PASSWORD, Role.VIEWER));

        assertThat(created.username()).isEqualTo("demo.user");
        verify(users).existsByUsername("demo.user");
    }

    @Test
    void passwordIsStoredAsABcryptHash() {
        service.create("admin", new CreateUserRequest("demo", PASSWORD, Role.VIEWER));

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(users).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getPasswordHash()).startsWith("$2").isNotEqualTo(PASSWORD);
        assertThat(passwordEncoder.matches(PASSWORD, saved.getValue().getPasswordHash())).isTrue();
    }

    @Test
    void roleDefaultsToViewer() {
        UserResponse created = service.create("admin", new CreateUserRequest("demo", PASSWORD, null));

        assertThat(created.role()).isEqualTo(Role.VIEWER);
    }

    @Test
    void anAdminCanBeCreated() {
        UserResponse created = service.create("admin", new CreateUserRequest("second-admin", PASSWORD, Role.ADMIN));

        assertThat(created.role()).isEqualTo(Role.ADMIN);
    }

    @Test
    void takenUsernameIsAConflictAndNothingIsSaved() {
        when(users.existsByUsername("demo")).thenReturn(true);

        assertThatThrownBy(() -> service.create("admin", new CreateUserRequest("DEMO", PASSWORD, null)))
                .isInstanceOf(ConflictException.class)
                .hasMessage("A user called 'demo' already exists");
        verify(users, never()).saveAndFlush(any());
    }

    @Test
    void usernameTakenAtTheSameMomentIsAConflict() {
        when(users.saveAndFlush(any(User.class))).thenThrow(violation(UserService.UNIQUE_USERNAME));

        assertThatThrownBy(() -> service.create("admin", new CreateUserRequest("demo", PASSWORD, null)))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void otherDatabaseErrorsAreNotTurnedIntoConflicts() {
        DataIntegrityViolationException other = violation("chk_users_role");
        when(users.saveAndFlush(any(User.class))).thenThrow(other);

        assertThatThrownBy(() -> service.create("admin", new CreateUserRequest("demo", PASSWORD, null)))
                .isSameAs(other);
    }

    @Test
    void listReturnsUsersWithoutTheirHashes() {
        User user = new User("demo", passwordEncoder.encode(PASSWORD), Role.VIEWER);
        when(users.findAllByOrderByCreatedAtAscIdAsc()).thenReturn(List.of(user));

        List<UserResponse> listed = service.list();

        assertThat(listed).singleElement().satisfies(response -> {
            assertThat(response.username()).isEqualTo("demo");
            assertThat(response.toString()).doesNotContain("$2").doesNotContain(PASSWORD);
        });
    }

    private static DataIntegrityViolationException violation(String constraint) {
        return new DataIntegrityViolationException("could not execute statement",
                new ConstraintViolationException("duplicate", new SQLException("duplicate"), constraint));
    }
}
