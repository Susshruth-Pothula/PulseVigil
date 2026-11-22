package io.github.susshruthpothula.pulsevigil.auth;

import java.time.Instant;

public record ApiKeyResponse(
        Long id,
        String name,
        Role role,
        String prefix,
        Instant createdAt,
        Instant lastUsedAt,
        Instant revokedAt
) {
    static ApiKeyResponse from(ApiKey key) {
        return new ApiKeyResponse(
                key.getId(),
                key.getName(),
                key.getRole(),
                key.getPrefix(),
                key.getCreatedAt(),
                key.getLastUsedAt(),
                key.getRevokedAt());
    }
}
