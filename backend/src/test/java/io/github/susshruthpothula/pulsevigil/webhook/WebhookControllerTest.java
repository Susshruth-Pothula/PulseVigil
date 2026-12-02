package io.github.susshruthpothula.pulsevigil.webhook;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.susshruthpothula.pulsevigil.auth.ApiKey;
import io.github.susshruthpothula.pulsevigil.auth.ApiKeyService;
import io.github.susshruthpothula.pulsevigil.auth.Role;
import io.github.susshruthpothula.pulsevigil.auth.SecurityConfig;
import io.github.susshruthpothula.pulsevigil.auth.TokenService;
import io.github.susshruthpothula.pulsevigil.common.NotFoundException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(WebhookController.class)
@Import({SecurityConfig.class, TokenService.class})
class WebhookControllerTest {

    private static final Instant NOW = Instant.parse("2026-12-02T12:00:00Z");
    private static final String VALID = """
            {"name": "Team chat", "url": "https://hooks.example.com/abc", "reminderMinutes": 30}
            """;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private TokenService tokens;

    @MockitoBean
    private WebhookService service;

    @MockitoBean
    private ApiKeyService apiKeys;

    private final WebhookResponse hook = new WebhookResponse(4L, "Team chat", "https://hooks.example.com/abc",
            true, 30, NOW, NOW);

    @Test
    void adminCanListWebhooksWithoutSecrets() throws Exception {
        when(service.list()).thenReturn(List.of(hook));

        mvc.perform(get("/api/webhooks").header("Authorization", bearer(Role.ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(4))
                .andExpect(jsonPath("$[0].url").value("https://hooks.example.com/abc"))
                .andExpect(jsonPath("$[0].reminderMinutes").value(30))
                .andExpect(jsonPath("$[0].secret").doesNotExist());
    }

    @Test
    void viewerCantReadWebhooks() throws Exception {
        mvc.perform(get("/api/webhooks").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/webhooks/4").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @Test
    void viewerCantCreateWebhooks() throws Exception {
        mvc.perform(post("/api/webhooks").header("Authorization", bearer(Role.VIEWER))
                        .contentType(MediaType.APPLICATION_JSON).content(VALID))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @Test
    void noTokenIs401() throws Exception {
        mvc.perform(get("/api/webhooks")).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test
    void createShowsTheSecretOnce() throws Exception {
        when(service.create(any())).thenReturn(new CreatedWebhookResponse(4L, "Team chat",
                "https://hooks.example.com/abc", true, 30, "whsec_abc", NOW, NOW));

        mvc.perform(post("/api/webhooks").header("Authorization", bearer(Role.ADMIN))
                        .contentType(MediaType.APPLICATION_JSON).content(VALID))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/webhooks/4"))
                .andExpect(jsonPath("$.secret").value("whsec_abc"));

        verify(service).create(new WebhookRequest("Team chat", "https://hooks.example.com/abc", null, 30));
    }

    @Test
    void getAndUpdateDontReturnTheSecret() throws Exception {
        when(service.get(4L)).thenReturn(hook);
        when(service.update(eq(4L), any())).thenReturn(hook);

        mvc.perform(get("/api/webhooks/4").header("Authorization", bearer(Role.ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.secret").doesNotExist());
        mvc.perform(put("/api/webhooks/4").header("Authorization", bearer(Role.ADMIN))
                        .contentType(MediaType.APPLICATION_JSON).content(VALID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.secret").doesNotExist());
    }

    @Test
    void badUrlIs400WithFieldError() throws Exception {
        mvc.perform(post("/api/webhooks").header("Authorization", bearer(Role.ADMIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "Hook", "url": "ftp://user:pw@example.com"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.url").exists());
        verifyNoInteractions(service);
    }

    @Test
    void reminderOutOfRangeIs400() throws Exception {
        mvc.perform(post("/api/webhooks").header("Authorization", bearer(Role.ADMIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "Hook", "url": "https://example.com", "reminderMinutes": 4}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.reminderMinutes").exists());
        verifyNoInteractions(service);
    }

    @Test
    void missingNameIs400() throws Exception {
        mvc.perform(post("/api/webhooks").header("Authorization", bearer(Role.ADMIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"url": "https://example.com"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.name").exists());
    }

    @Test
    void unknownWebhookIs404() throws Exception {
        when(service.get(99L)).thenThrow(new NotFoundException("Webhook 99 not found"));

        mvc.perform(get("/api/webhooks/99").header("Authorization", bearer(Role.ADMIN)))
                .andExpect(status().isNotFound());
    }

    @Test
    void deleteIs204() throws Exception {
        mvc.perform(delete("/api/webhooks/4").header("Authorization", bearer(Role.ADMIN)))
                .andExpect(status().isNoContent());
        verify(service).delete(4L);
    }

    @Test
    void adminApiKeyCanManageWebhooks() throws Exception {
        when(apiKeys.authenticate("pv_admin")).thenReturn(Optional.of(apiKey(Role.ADMIN)));
        when(service.list()).thenReturn(List.of(hook));

        mvc.perform(get("/api/webhooks").header("X-API-Key", "pv_admin"))
                .andExpect(status().isOk());
    }

    @Test
    void viewerApiKeyCantReadWebhooks() throws Exception {
        when(apiKeys.authenticate("pv_viewer")).thenReturn(Optional.of(apiKey(Role.VIEWER)));

        mvc.perform(get("/api/webhooks").header("X-API-Key", "pv_viewer"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    private ApiKey apiKey(Role role) {
        return new ApiKey(1L, "ci", "pv_abcdefgh", "hash", role, NOW);
    }

    private String bearer(Role role) {
        return "Bearer " + tokens.issue("someone", role).value();
    }
}
