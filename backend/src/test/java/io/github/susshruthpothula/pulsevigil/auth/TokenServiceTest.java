package io.github.susshruthpothula.pulsevigil.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidationException;

class TokenServiceTest {

    private final SecurityConfig config = new SecurityConfig();
    private final SecretKey key = config.jwtSigningKey("a-test-secret-that-is-at-least-32-bytes");
    private final JwtDecoder decoder = config.jwtDecoder(key);

    @Test
    void issuedTokenDecodesWithTheRightClaims() {
        TokenService tokens = new TokenService(config.jwtEncoder(key), Duration.ofHours(1));

        TokenService.IssuedToken issued = tokens.issue("admin", Role.ADMIN);
        Jwt jwt = decoder.decode(issued.value());

        assertThat(jwt.getSubject()).isEqualTo("admin");
        assertThat(jwt.getClaimAsString("iss")).isEqualTo("pulsevigil");
        assertThat(jwt.getClaimAsStringList("roles")).containsExactly("ADMIN");
        assertThat(jwt.getExpiresAt()).isEqualTo(issued.expiresAt());
        assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt())).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void tokenSignedWithAnotherKeyIsRejected() {
        SecretKey otherKey = config.jwtSigningKey("another-secret-that-is-at-least-32-bytes");
        TokenService otherTokens = new TokenService(config.jwtEncoder(otherKey), Duration.ofHours(1));

        String token = otherTokens.issue("admin", Role.ADMIN).value();

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void expiredTokenIsRejected() {
        Clock twoHoursAgo = Clock.fixed(Instant.now().minus(2, ChronoUnit.HOURS), ZoneOffset.UTC);
        TokenService tokens = new TokenService(config.jwtEncoder(key), Duration.ofHours(1), twoHoursAgo);

        String token = tokens.issue("admin", Role.ADMIN).value();

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtValidationException.class);
    }

    @Test
    void shortSecretIsRefused() {
        assertThatThrownBy(() -> config.jwtSigningKey("too-short"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining("too-short");
    }

    @Test
    void emptySecretFallsBackToARandomKey() {
        SecretKey first = config.jwtSigningKey("");
        SecretKey second = config.jwtSigningKey("");

        assertThat(first.getEncoded()).hasSize(SecurityConfig.MIN_SECRET_BYTES);
        assertThat(first.getEncoded()).isNotEqualTo(second.getEncoded());
    }
}
