package io.github.susshruthpothula.pulsevigil.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class UserFlowTest {

    private static final String PREFIX = "users-flow-";
    private static final String ADMIN_PASSWORD = "admin-password";
    private static final String PASSWORD = "viewer-password-123";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserRepository users;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private String adminJwt;

    @BeforeEach
    void setUp() throws Exception {
        removeTestUsers();
        users.save(new User(PREFIX + "admin", passwordEncoder.encode(ADMIN_PASSWORD), Role.ADMIN));
        adminJwt = "Bearer " + login(PREFIX + "admin", ADMIN_PASSWORD);
    }

    @AfterEach
    void tearDown() {
        removeTestUsers();
    }

    @Test
    void adminCreatesAViewerWhoCanReadButNotWrite() throws Exception {
        createUser(PREFIX + "viewer", PASSWORD, "VIEWER");
        String viewerJwt = "Bearer " + login(PREFIX + "viewer", PASSWORD);

        mvc.perform(get("/api/auth/me").header("Authorization", viewerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roles[0]").value("VIEWER"));
        mvc.perform(get("/api/monitors").header("Authorization", viewerJwt))
                .andExpect(status().isOk());
        mvc.perform(post("/api/monitors").header("Authorization", viewerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "Not allowed", "type": "HTTP", "target": "https://example.com"}
                                """))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/users").header("Authorization", viewerJwt))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/users").header("Authorization", viewerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(PREFIX + "sneaky", PASSWORD, "ADMIN")))
                .andExpect(status().isForbidden());

        assertThat(users.findByUsername(PREFIX + "sneaky")).isEmpty();
    }

    @Test
    void adminApiKeyCannotCreateOrListUsers() throws Exception {
        String keyBody = mvc.perform(post("/api/api-keys").header("Authorization", adminJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\": \"admin key\", \"role\": \"ADMIN\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String adminKey = JsonPath.read(keyBody, "$.key");

        mvc.perform(post("/api/users").header(ApiKeyAuthenticationFilter.HEADER, adminKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(PREFIX + "from-key", PASSWORD, "ADMIN")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/users").header(ApiKeyAuthenticationFilter.HEADER, adminKey))
                .andExpect(status().isForbidden());

        assertThat(users.findByUsername(PREFIX + "from-key")).isEmpty();
    }

    @Test
    void createdUserIsNormalizedAndTheSameNameAgainIs409() throws Exception {
        createUser("  Users-Flow-Mixed  ", PASSWORD, null);

        mvc.perform(post("/api/users").header("Authorization", adminJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(PREFIX + "MIXED", "another-password", null)))
                .andExpect(status().isConflict());

        User stored = users.findByUsername(PREFIX + "mixed").orElseThrow();
        assertThat(stored.getRole()).isEqualTo(Role.VIEWER);
        assertThat(passwordEncoder.matches(PASSWORD, stored.getPasswordHash())).isTrue();
    }

    @Test
    void passwordIsHashedAndNeverSentBackOrLogged(CapturedOutput output) throws Exception {
        int logStart = output.getAll().length();
        String created = createUser(PREFIX + "secret", PASSWORD, "VIEWER");
        String listed = mvc.perform(get("/api/users").header("Authorization", adminJwt))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        User stored = users.findByUsername(PREFIX + "secret").orElseThrow();
        assertThat(stored.getPasswordHash()).startsWith("$2").isNotEqualTo(PASSWORD);
        assertThat(created).doesNotContain(PASSWORD).doesNotContain(stored.getPasswordHash());
        assertThat(listed).doesNotContain(PASSWORD).doesNotContain(stored.getPasswordHash());
        assertThat(output.getAll().substring(logStart))
                .contains("Created user '" + PREFIX + "secret' as VIEWER (by " + PREFIX + "admin)")
                .doesNotContain(PASSWORD)
                .doesNotContain(stored.getPasswordHash());
    }

    @Test
    void listIsOldestFirst() throws Exception {
        createUser(PREFIX + "first", PASSWORD, null);
        createUser(PREFIX + "second", PASSWORD, null);

        String listed = mvc.perform(get("/api/users").header("Authorization", adminJwt))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        List<String> names = JsonPath.read(listed, "$[*].username");
        assertThat(names).containsSubsequence(PREFIX + "admin", PREFIX + "first", PREFIX + "second");
    }

    @Test
    void sameNameCreatedAtTheSameMomentGivesOne201AndTheRest409() throws Exception {
        int requests = 8;
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(requests)) {
            for (int i = 0; i < requests; i++) {
                String password = "racing-password-" + i;
                results.add(pool.submit(() -> {
                    start.await();
                    return mvc.perform(post("/api/users").header("Authorization", adminJwt)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(body(PREFIX + "racer", password, null)))
                            .andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> result : results) {
                statuses.add(result.get(60, TimeUnit.SECONDS));
            }

            assertThat(statuses).containsOnly(201, 409);
            assertThat(statuses).filteredOn(code -> code == 201).hasSize(1);
        }
        assertThat(users.findAll()).filteredOn(u -> u.getUsername().equals(PREFIX + "racer")).hasSize(1);
    }

    private String createUser(String username, String password, String role) throws Exception {
        return mvc.perform(post("/api/users").header("Authorization", adminJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(username, password, role)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
    }

    private String login(String username, String password) throws Exception {
        String response = mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\": \"" + username + "\", \"password\": \"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(response, "$.token");
    }

    private static String body(String username, String password, String role) {
        String roleField = role == null ? "" : ", \"role\": \"" + role + "\"";
        return "{\"username\": \"" + username + "\", \"password\": \"" + password + "\"" + roleField + "}";
    }

    private void removeTestUsers() {
        users.deleteAll(users.findAll().stream().filter(u -> u.getUsername().startsWith(PREFIX)).toList());
    }
}
