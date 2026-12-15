package io.github.susshruthpothula.pulsevigil.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.susshruthpothula.pulsevigil.common.ConflictException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

@WebMvcTest(UserController.class)
@Import({SecurityConfig.class, TokenService.class})
class UserControllerTest {

    private static final String PASSWORD = "demo-password-123";

    private static final UserResponse CREATED =
            new UserResponse(7L, "demo", Role.VIEWER, Instant.parse("2026-12-15T10:00:00Z"));

    private final JsonMapper json = JsonMapper.builder().build();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private TokenService tokens;

    @MockitoBean
    private UserService service;

    @MockitoBean
    private ApiKeyService apiKeys;

    @Test
    void adminCreatesAUser() throws Exception {
        when(service.create(eq("admin"), any())).thenReturn(CREATED);

        String body = mvc.perform(post("/api/users").header("Authorization", bearer(Role.ADMIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request(" Demo ", PASSWORD, "VIEWER")))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/users/7"))
                .andExpect(jsonPath("$.id").value(7))
                .andExpect(jsonPath("$.username").value("demo"))
                .andExpect(jsonPath("$.role").value("VIEWER"))
                .andExpect(jsonPath("$.createdAt").value("2026-12-15T10:00:00Z"))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain(PASSWORD).doesNotContain("$2");
        ArgumentCaptor<CreateUserRequest> sent = ArgumentCaptor.forClass(CreateUserRequest.class);
        verify(service).create(eq("admin"), sent.capture());
        assertThat(sent.getValue().username()).isEqualTo(" Demo ");
        assertThat(sent.getValue().password()).isEqualTo(PASSWORD);
    }

    @Test
    void adminListsUsers() throws Exception {
        when(service.list()).thenReturn(List.of(CREATED));

        mvc.perform(get("/api/users").header("Authorization", bearer(Role.ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].username").value("demo"))
                .andExpect(jsonPath("$[0].password").doesNotExist())
                .andExpect(jsonPath("$[0].passwordHash").doesNotExist());
    }

    @Test
    void takenUsernameIs409() throws Exception {
        when(service.create(any(), any())).thenThrow(new ConflictException("A user called 'demo' already exists"));

        mvc.perform(post("/api/users").header("Authorization", bearer(Role.ADMIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request("demo", PASSWORD, null)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("A user called 'demo' already exists"));
    }

    @Test
    void withoutALoginIs401() throws Exception {
        mvc.perform(get("/api/users")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/users").contentType(MediaType.APPLICATION_JSON)
                        .content(request("demo", PASSWORD, null)))
                .andExpect(status().isUnauthorized());
        verify(service, never()).create(any(), any());
    }

    @Test
    void viewerIs403() throws Exception {
        mvc.perform(get("/api/users").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/users").header("Authorization", bearer(Role.VIEWER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request("demo", PASSWORD, null)))
                .andExpect(status().isForbidden());
        verify(service, never()).create(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "two words", "ümlaut", "slash/name", "semi;colon",
            "a123456789012345678901234567890123456789012345678901"})
    void invalidUsernamesAre400(String username) throws Exception {
        mvc.perform(post("/api/users").header("Authorization", bearer(Role.ADMIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request(username, PASSWORD, null)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.username").exists());
        verify(service, never()).create(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "demo.user_1-x", "  padded  ",
            "a1234567890123456789012345678901234567890123456789"})
    void validUsernamesAreAccepted(String username) throws Exception {
        when(service.create(any(), any())).thenReturn(CREATED);

        mvc.perform(post("/api/users").header("Authorization", bearer(Role.ADMIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request(username, PASSWORD, null)))
                .andExpect(status().isCreated());
    }

    @Test
    void missingUsernameIs400() throws Exception {
        mvc.perform(post("/api/users").header("Authorization", bearer(Role.ADMIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\": \"" + PASSWORD + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.username").exists());
    }

    @Test
    void missingPasswordIs400() throws Exception {
        mvc.perform(post("/api/users").header("Authorization", bearer(Role.ADMIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\": \"demo\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.password").value("must not be empty"));
    }

    @Test
    void shortPasswordIs400() throws Exception {
        mvc.perform(post("/api/users").header("Authorization", bearer(Role.ADMIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request("demo", "seven77", null)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.password").value("must be at least 8 characters"));
        verify(service, never()).create(any(), any());
    }

    @Test
    void passwordOver72BytesIs400EvenWhenItHasFewCharacters() throws Exception {
        String tooLong = "é".repeat(37);

        String body = mvc.perform(post("/api/users").header("Authorization", bearer(Role.ADMIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request("demo", tooLong, null)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.password").value("must be at most 72 bytes"))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain(tooLong);
        verify(service, never()).create(any(), any());
    }

    @Test
    void passwordOfExactly72BytesIsAcceptedAsIs() throws Exception {
        String exactly72 = "é".repeat(36);
        when(service.create(any(), any())).thenReturn(CREATED);

        mvc.perform(post("/api/users").header("Authorization", bearer(Role.ADMIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request("demo", exactly72, null)))
                .andExpect(status().isCreated());

        ArgumentCaptor<CreateUserRequest> sent = ArgumentCaptor.forClass(CreateUserRequest.class);
        verify(service).create(eq("admin"), sent.capture());
        assertThat(sent.getValue().password()).isEqualTo(exactly72);
    }

    @Test
    void unknownRoleIs400() throws Exception {
        mvc.perform(post("/api/users").header("Authorization", bearer(Role.ADMIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request("demo", PASSWORD, "OWNER")))
                .andExpect(status().isBadRequest());
        verify(service, never()).create(any(), any());
    }

    @Test
    void requestToStringLeavesOutThePassword() {
        CreateUserRequest request = new CreateUserRequest("demo", PASSWORD, Role.VIEWER);

        assertThat(request.toString()).contains("demo").contains("VIEWER").doesNotContain(PASSWORD);
    }

    private String bearer(Role role) {
        return "Bearer " + tokens.issue(role == Role.ADMIN ? "admin" : "viewer", role).value();
    }

    private String request(String username, String password, String role) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("username", username);
        body.put("password", password);
        if (role != null) {
            body.put("role", role);
        }
        return json.writeValueAsString(body);
    }
}
