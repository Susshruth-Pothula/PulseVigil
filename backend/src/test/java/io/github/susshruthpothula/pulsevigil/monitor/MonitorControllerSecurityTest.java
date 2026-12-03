package io.github.susshruthpothula.pulsevigil.monitor;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.susshruthpothula.pulsevigil.auth.ApiKeyService;
import io.github.susshruthpothula.pulsevigil.auth.Role;
import io.github.susshruthpothula.pulsevigil.auth.SecurityConfig;
import io.github.susshruthpothula.pulsevigil.auth.TokenService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

// Uses real signed tokens, so the roles claim goes through the same converter as in the app.
@WebMvcTest(MonitorController.class)
@Import({SecurityConfig.class, TokenService.class})
class MonitorControllerSecurityTest {

    private static final String BODY = """
            {"name": "Example", "type": "HTTP", "target": "https://example.com"}
            """;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private TokenService tokens;

    @Autowired
    private JwtEncoder jwtEncoder;

    @MockitoBean
    private MonitorService service;

    // SecurityConfig needs it for the API key filter; these requests use JWTs
    @MockitoBean
    private ApiKeyService apiKeys;

    private final MonitorResponse example = new MonitorResponse(1L, "Example", MonitorType.HTTP,
            "https://example.com", 60, 5000, null, true, Instant.now(), Instant.now(), false);

    @Test
    void noTokenIs401ForReadsAndWrites() throws Exception {
        mvc.perform(get("/api/monitors")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/monitors/1")).andExpect(status().isUnauthorized());
        mvc.perform(json(post("/api/monitors"))).andExpect(status().isUnauthorized());
        mvc.perform(json(put("/api/monitors/1"))).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/monitors/1")).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test
    void viewerCanRead() throws Exception {
        when(service.list()).thenReturn(List.of(example));
        when(service.get(1L)).thenReturn(example);
        String token = bearer(Role.VIEWER);

        mvc.perform(get("/api/monitors").header("Authorization", token)).andExpect(status().isOk());
        mvc.perform(get("/api/monitors/1").header("Authorization", token)).andExpect(status().isOk());
    }

    @Test
    void viewerCannotWrite() throws Exception {
        String token = bearer(Role.VIEWER);

        mvc.perform(json(post("/api/monitors")).header("Authorization", token)).andExpect(status().isForbidden());
        mvc.perform(json(put("/api/monitors/1")).header("Authorization", token)).andExpect(status().isForbidden());
        mvc.perform(delete("/api/monitors/1").header("Authorization", token)).andExpect(status().isForbidden());
        verify(service, never()).create(any());
        verify(service, never()).update(eq(1L), any());
        verify(service, never()).delete(1L);
    }

    @Test
    void adminCanReadAndWrite() throws Exception {
        when(service.list()).thenReturn(List.of(example));
        when(service.create(any())).thenReturn(example);
        when(service.update(eq(1L), any())).thenReturn(example);
        String token = bearer(Role.ADMIN);

        mvc.perform(get("/api/monitors").header("Authorization", token)).andExpect(status().isOk());
        mvc.perform(json(post("/api/monitors")).header("Authorization", token)).andExpect(status().isCreated());
        mvc.perform(json(put("/api/monitors/1")).header("Authorization", token)).andExpect(status().isOk());
        mvc.perform(delete("/api/monitors/1").header("Authorization", token)).andExpect(status().isNoContent());
        verify(service).delete(1L);
    }

    @Test
    void tokenWithoutAKnownRoleCannotReadOrWrite() throws Exception {
        String noRole = "Bearer " + signedToken(null);
        String unknownRole = "Bearer " + signedToken(List.of("ROOT"));

        mvc.perform(get("/api/monitors").header("Authorization", noRole)).andExpect(status().isForbidden());
        mvc.perform(json(post("/api/monitors")).header("Authorization", noRole)).andExpect(status().isForbidden());
        mvc.perform(get("/api/monitors").header("Authorization", unknownRole)).andExpect(status().isForbidden());
        mvc.perform(json(post("/api/monitors")).header("Authorization", unknownRole)).andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    private String bearer(Role role) {
        return "Bearer " + tokens.issue("someone", role).value();
    }

    // a validly signed token with whatever roles claim the test wants (or none)
    private String signedToken(List<String> roles) {
        Instant now = Instant.now();
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer("pulsevigil")
                .subject("someone")
                .issuedAt(now)
                .expiresAt(now.plusSeconds(300));
        if (roles != null) {
            claims.claim("roles", roles);
        }
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return jwtEncoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request) {
        return request.contentType(MediaType.APPLICATION_JSON).content(BODY);
    }
}
