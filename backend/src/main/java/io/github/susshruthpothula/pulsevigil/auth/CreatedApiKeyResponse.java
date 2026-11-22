package io.github.susshruthpothula.pulsevigil.auth;

import java.time.Instant;

// The only response that ever contains the key itself. It can't be shown again later.
public record CreatedApiKeyResponse(
        Long id,
        String name,
        Role role,
        String prefix,
        String key,
        Instant createdAt
) {
}
