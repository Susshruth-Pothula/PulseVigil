package io.github.susshruthpothula.pulsevigil.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

class JwtRolesTest {

    @Test
    void adminRoleBecomesRoleAdmin() {
        assertThat(authoritiesFor(List.of("ADMIN"))).containsExactly("ROLE_ADMIN");
    }

    @Test
    void viewerRoleBecomesRoleViewer() {
        assertThat(authoritiesFor(List.of("VIEWER"))).containsExactly("ROLE_VIEWER");
    }

    @Test
    void unknownRolesAreIgnored() {
        assertThat(authoritiesFor(List.of("ROOT", "admin", "ROLE_ADMIN"))).isEmpty();
    }

    @Test
    void tokenWithoutRolesGetsNoAuthorities() {
        assertThat(authoritiesFor(null)).isEmpty();
    }

    @Test
    void scopeClaimIsNotUsed() {
        Jwt jwt = jwtBuilder().claim("scope", "ADMIN").build();

        assertThat(namesOf(SecurityConfig.jwtAuthenticationConverter().convert(jwt))).isEmpty();
    }

    @Test
    void usernameComesFromTheSubject() {
        Authentication authentication = SecurityConfig.jwtAuthenticationConverter()
                .convert(jwtBuilder().claim("roles", List.of("VIEWER")).build());

        assertThat(authentication.getName()).isEqualTo("someone");
    }

    private static List<String> authoritiesFor(List<String> roles) {
        Jwt.Builder builder = jwtBuilder();
        if (roles != null) {
            builder.claim("roles", roles);
        }
        return namesOf(SecurityConfig.jwtAuthenticationConverter().convert(builder.build()));
    }

    // only the role authorities, nothing else Spring might add
    private static List<String> namesOf(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(name -> name.startsWith("ROLE_") || name.startsWith("SCOPE_"))
                .toList();
    }

    private static Jwt.Builder jwtBuilder() {
        Instant now = Instant.now();
        return Jwt.withTokenValue("token")
                .header("alg", "HS256")
                .subject("someone")
                .issuedAt(now)
                .expiresAt(now.plusSeconds(60));
    }
}
