package io.github.susshruthpothula.pulsevigil.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

// Runs against the same local Postgres as the other @SpringBootTest tests.
@SpringBootTest
@AutoConfigureMockMvc
class ApiKeyFlowTest {

    private static final String MONITOR = """
            {"name": "API key test", "type": "HTTP", "target": "https://example.com"}
            """;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserRepository users;

    @Autowired
    private ApiKeyRepository apiKeys;

    @Autowired
    private MonitorRepository monitors;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private User admin;
    private User viewer;
    private String adminJwt;
    private final List<Long> createdMonitorIds = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        admin = users.save(new User("keys-admin", passwordEncoder.encode("admin-password"), Role.ADMIN));
        viewer = users.save(new User("keys-viewer", passwordEncoder.encode("viewer-password"), Role.VIEWER));
        adminJwt = "Bearer " + login("keys-admin", "admin-password");
    }

    @AfterEach
    void tearDown() {
        // the users' API keys are deleted with them (ON DELETE CASCADE)
        users.delete(admin);
        users.delete(viewer);
        createdMonitorIds.forEach(monitors::deleteById);
    }

    @Test
    void adminLoggedInWithPasswordCanCreateListAndRevokeKeys() throws Exception {
        String body = mvc.perform(post("/api/api-keys").header("Authorization", adminJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "CI job", "role": "VIEWER"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("CI job"))
                .andExpect(jsonPath("$.role").value("VIEWER"))
                .andReturn().getResponse().getContentAsString();
        String key = JsonPath.read(body, "$.key");
        long id = ((Number) JsonPath.read(body, "$.id")).longValue();
        assertThat(key).startsWith("pv_");
        assertThat((String) JsonPath.read(body, "$.prefix")).isEqualTo(key.substring(0, 11));

        // the list never shows the key or its hash again
        mvc.perform(get("/api/api-keys").header("Authorization", adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == " + id + ")].prefix").value(key.substring(0, 11)))
                .andExpect(jsonPath("$[?(@.id == " + id + ")].key").doesNotExist())
                .andExpect(jsonPath("$[?(@.id == " + id + ")].keyHash").doesNotExist())
                .andExpect(jsonPath("$[?(@.id == " + id + ")].revokedAt").value(org.hamcrest.Matchers.contains(
                        org.hamcrest.Matchers.nullValue())));

        mvc.perform(delete("/api/api-keys/" + id).header("Authorization", adminJwt))
                .andExpect(status().isNoContent());

        assertThat(apiKeys.findById(id).orElseThrow().getRevokedAt()).isNotNull();
    }

    @Test
    void adminApiKeyCannotCreateListOrRevokeKeys() throws Exception {
        String adminKey = createKey("admin key", Role.ADMIN);
        long otherKeyId = keyId(createKey("other key", Role.VIEWER));

        mvc.perform(post("/api/api-keys").header(ApiKeyAuthenticationFilter.HEADER, adminKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "made by a key", "role": "ADMIN"}
                                """))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/api-keys").header(ApiKeyAuthenticationFilter.HEADER, adminKey))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/api-keys/" + otherKeyId).header(ApiKeyAuthenticationFilter.HEADER, adminKey))
                .andExpect(status().isForbidden());

        // nothing changed: still only the two keys, and the other key is still active
        assertThat(apiKeys.findAll()).filteredOn(k -> k.getUserId().equals(admin.getId())).hasSize(2);
        assertThat(apiKeys.findById(otherKeyId).orElseThrow().isActive()).isTrue();
    }

    @Test
    void viewerCannotManageKeysEvenWhenLoggedIn() throws Exception {
        String viewerJwt = "Bearer " + login("keys-viewer", "viewer-password");
        long keyId = keyId(createKey("some key", Role.VIEWER));

        mvc.perform(get("/api/api-keys").header("Authorization", viewerJwt))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/api-keys").header("Authorization", viewerJwt)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\": \"x\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/api-keys/" + keyId).header("Authorization", viewerJwt))
                .andExpect(status().isForbidden());
    }

    @Test
    void keyManagementNeedsALogin() throws Exception {
        mvc.perform(get("/api/api-keys")).andExpect(status().isUnauthorized());
    }

    @Test
    void viewerKeyCanReadButNotWrite() throws Exception {
        String key = createKey("read only", Role.VIEWER);

        mvc.perform(get("/api/monitors").header(ApiKeyAuthenticationFilter.HEADER, key))
                .andExpect(status().isOk());
        mvc.perform(post("/api/monitors").header(ApiKeyAuthenticationFilter.HEADER, key)
                        .contentType(MediaType.APPLICATION_JSON).content(MONITOR))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminKeyCanWrite() throws Exception {
        String key = createKey("writer", Role.ADMIN);

        String body = mvc.perform(post("/api/monitors").header(ApiKeyAuthenticationFilter.HEADER, key)
                        .contentType(MediaType.APPLICATION_JSON).content(MONITOR))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        createdMonitorIds.add(((Number) JsonPath.read(body, "$.id")).longValue());
    }

    @Test
    void wrongKeyIs401() throws Exception {
        mvc.perform(get("/api/monitors").header(ApiKeyAuthenticationFilter.HEADER, "pv_this-key-does-not-exist"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void revokedKeyStopsWorking() throws Exception {
        String key = createKey("short lived", Role.VIEWER);
        mvc.perform(get("/api/monitors").header(ApiKeyAuthenticationFilter.HEADER, key))
                .andExpect(status().isOk());

        mvc.perform(delete("/api/api-keys/" + keyId(key)).header("Authorization", adminJwt))
                .andExpect(status().isNoContent());

        mvc.perform(get("/api/monitors").header(ApiKeyAuthenticationFilter.HEADER, key))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void usingAKeyRecordsWhenItWasUsed() throws Exception {
        String key = createKey("tracked", Role.VIEWER);

        mvc.perform(get("/api/monitors").header(ApiKeyAuthenticationFilter.HEADER, key))
                .andExpect(status().isOk());

        assertThat(apiKeys.findById(keyId(key)).orElseThrow().getLastUsedAt()).isNotNull();
    }

    @Test
    void onlyTheHashIsStored() throws Exception {
        String key = createKey("stored", Role.VIEWER);

        ApiKey stored = apiKeys.findByKeyHash(ApiKeyService.hash(key)).orElseThrow();
        assertThat(stored.getKeyHash()).isNotEqualTo(key).hasSize(64);
        assertThat(apiKeys.findAll()).allSatisfy(row -> {
            assertThat(row.getKeyHash()).isNotEqualTo(key);
            assertThat(row.getName()).doesNotContain(key);
            assertThat(row.getPrefix()).hasSize(11);
        });
    }

    @Test
    void sendingAKeyAndATokenTogetherIs400() throws Exception {
        String key = createKey("both", Role.VIEWER);

        mvc.perform(get("/api/monitors")
                        .header(ApiKeyAuthenticationFilter.HEADER, key)
                        .header("Authorization", adminJwt))
                .andExpect(status().isBadRequest());
    }

    private String createKey(String name, Role role) throws Exception {
        String body = mvc.perform(post("/api/api-keys").header("Authorization", adminJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\": \"" + name + "\", \"role\": \"" + role + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.key");
    }

    private long keyId(String key) {
        return apiKeys.findByKeyHash(ApiKeyService.hash(key)).orElseThrow().getId();
    }

    private String login(String username, String password) throws Exception {
        String body = mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\": \"" + username + "\", \"password\": \"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.token");
    }
}
