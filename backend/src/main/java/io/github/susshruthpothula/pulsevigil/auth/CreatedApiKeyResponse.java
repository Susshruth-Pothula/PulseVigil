package io.github.susshruthpothula.pulsevigil.auth;

import java.time.Instant;

public record CreatedApiKeyResponse(
        Long id,
        String name,
        Role role,
        String prefix,
        String key,
        Instant createdAt
) {
}
