package io.github.susshruthpothula.pulsevigil.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateApiKeyRequest(
        @NotBlank @Size(max = 100) String name,
        Role role
) {
    // read-only unless asked for otherwise
    Role roleOrDefault() {
        return role != null ? role : Role.VIEWER;
    }
}
