package io.github.susshruthpothula.pulsevigil.auth;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record CreateUserRequest(
        @NotNull
        @Pattern(regexp = "\\s*[A-Za-z0-9._-]{1,50}\\s*",
                message = "must be 1 to 50 letters, digits, dots, underscores or hyphens")
        String username,
        @UserPassword String password,
        Role role
) {
    Role roleOrDefault() {
        return role != null ? role : Role.VIEWER;
    }

    @Override
    public String toString() {
        return "CreateUserRequest[username=" + username + ", role=" + role + "]";
    }
}
