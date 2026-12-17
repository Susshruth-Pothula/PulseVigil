package io.github.susshruthpothula.pulsevigil.auth;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import io.github.susshruthpothula.pulsevigil.live.LiveUpdatesConfig;
import io.github.susshruthpothula.pulsevigil.metrics.ManagementPort;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorityAuthorizationManager;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

@Configuration
public class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

    static final int MIN_SECRET_BYTES = 32;

    public static final List<String> PUBLIC_READ_PATHS = List.of(
            "/api/monitors",
            "/api/monitors/{id:\\d+}",
            "/api/monitors/{id:\\d+}/results",
            "/api/monitors/{id:\\d+}/results/range",
            "/api/monitors/{id:\\d+}/uptime",
            "/api/uptime",
            "/api/monitors/{id:\\d+}/quorum",
            "/api/quorum",
            "/api/incidents",
            "/api/incidents/{id:\\d+}",
            "/api/monitors/{id:\\d+}/incidents");

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, ApiKeyService apiKeys,
                                            ObjectProvider<ManagementPort> managementPort,
                                            @Value("${pulsevigil.public-read.enabled:false}") boolean publicRead)
            throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .httpBasic(basic -> basic.disable())
                .formLogin(form -> form.disable())
                .logout(logout -> logout.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/prometheus", "/actuator/prometheus/**")
                        .access((authentication, context) -> new AuthorizationDecision(
                                isManagementRequest(managementPort.getIfAvailable(), context.getRequest())))
                        .requestMatchers(HttpMethod.POST, "/api/auth/login").permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info", "/error").permitAll()
                        .requestMatchers("/api/auth/**").authenticated()
                        .requestMatchers(HttpMethod.GET, LiveUpdatesConfig.PATH).permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/public/**").permitAll()
                        .requestMatchers("/api/api-keys/**").access(adminLoggedInWithPassword())
                        .requestMatchers("/api/users/**").access(adminLoggedInWithPassword())
                        .requestMatchers("/api/webhooks/**").hasRole(Role.ADMIN.name())
                        .requestMatchers(HttpMethod.GET, PUBLIC_READ_PATHS.toArray(String[]::new))
                        .access(publicRead ? (authentication, context) -> new AuthorizationDecision(true)
                                : AuthorityAuthorizationManager.hasAnyRole(Role.ADMIN.name(), Role.VIEWER.name()))
                        .requestMatchers(HttpMethod.GET, "/api/**").hasAnyRole(Role.ADMIN.name(), Role.VIEWER.name())
                        .requestMatchers("/api/**").hasRole(Role.ADMIN.name())
                        .anyRequest().authenticated())
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter())))
                .addFilterBefore(new ApiKeyAuthenticationFilter(apiKeys), BearerTokenAuthenticationFilter.class);
        return http.build();
    }

    static boolean isManagementRequest(ManagementPort managementPort, HttpServletRequest request) {
        return managementPort != null && managementPort.isManagementRequest(request);
    }

    static AuthorizationManager<RequestAuthorizationContext> adminLoggedInWithPassword() {
        return AuthorizationManagers.allOf(
                AuthorityAuthorizationManager.hasRole(Role.ADMIN.name()),
                (authentication, context) -> new AuthorizationDecision(
                        authentication.get() instanceof JwtAuthenticationToken));
    }

    static JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(SecurityConfig::rolesToAuthorities);
        return converter;
    }

    public static Collection<GrantedAuthority> rolesToAuthorities(Jwt jwt) {
        List<String> roles = jwt.getClaimAsStringList(TokenService.ROLES_CLAIM);
        if (roles == null) {
            return List.of();
        }
        return Arrays.stream(Role.values())
                .filter(role -> roles.contains(role.name()))
                .<GrantedAuthority>map(role -> new SimpleGrantedAuthority("ROLE_" + role.name()))
                .toList();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    SecretKey jwtSigningKey(@Value("${pulsevigil.auth.jwt.secret:}") String secret) {
        if (secret.isBlank()) {
            log.warn("JWT_SECRET is not set, so a random signing key is being used. "
                    + "This is only meant for local development: tokens stop working when the app restarts.");
            byte[] random = new byte[MIN_SECRET_BYTES];
            new SecureRandom().nextBytes(random);
            return new SecretKeySpec(random, "HmacSHA256");
        }
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException("JWT_SECRET must be at least " + MIN_SECRET_BYTES + " bytes long");
        }
        return new SecretKeySpec(bytes, "HmacSHA256");
    }

    @Bean
    JwtEncoder jwtEncoder(SecretKey jwtSigningKey) {
        return new NimbusJwtEncoder(new ImmutableSecret<>(jwtSigningKey));
    }

    @Bean
    JwtDecoder jwtDecoder(SecretKey jwtSigningKey) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(jwtSigningKey)
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(TokenService.ISSUER));
        return decoder;
    }
}
