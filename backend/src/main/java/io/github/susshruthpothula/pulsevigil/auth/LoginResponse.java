package io.github.susshruthpothula.pulsevigil.auth;

import java.time.Instant;

public record LoginResponse(String token, String tokenType, Instant expiresAt) {
}
