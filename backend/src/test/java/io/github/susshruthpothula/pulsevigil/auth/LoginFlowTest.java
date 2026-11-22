package io.github.susshruthpothula.pulsevigil.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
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
class LoginFlowTest {

    private static final String MONITOR = """
            {"name": "Login flow test", "type": "HTTP", "target": "https://example.com"}
            """;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserRepository users;

    @Autowired
    private MonitorRepository monitors;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private User admin;
    private User viewer;
    private Long createdMonitorId;

    @BeforeEach
    void setUp() {
        admin = users.save(new User("flow-admin", passwordEncoder.encode("admin-password"), Role.ADMIN));
        viewer = users.save(new User("flow-viewer", passwordEncoder.encode("viewer-password"), Role.VIEWER));
    }

    @AfterEach
    void tearDown() {
        users.delete(admin);
        users.delete(viewer);
        if (createdMonitorId != null) {
            monitors.deleteById(createdMonitorId);
        }
    }

    @Test
    void passwordIsStoredAsAHashWithTheRole() {
        User stored = users.findByUsername("flow-viewer").orElseThrow();

        assertThat(stored.getPasswordHash()).isNotEqualTo("viewer-password").startsWith("$2a$");
        assertThat(stored.getRole()).isEqualTo(Role.VIEWER);
    }

    @Test
    void loginThenUseTheToken() throws Exception {
        String token = login("Flow-Admin", "admin-password");

        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("flow-admin"))
                .andExpect(jsonPath("$.roles[0]").value("ADMIN"));
    }

    @Test
    void wrongPasswordIs401() throws Exception {
        mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username": "flow-admin", "password": "not-the-password"}
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Invalid username or password"));
    }

    @Test
    void apiNeedsAToken() throws Exception {
        mvc.perform(get("/api/monitors")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/monitors/1/results")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/monitors").contentType(MediaType.APPLICATION_JSON).content(MONITOR))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void adminCanCreateAndViewerCanOnlyRead() throws Exception {
        String adminToken = "Bearer " + login("flow-admin", "admin-password");
        String viewerToken = "Bearer " + login("flow-viewer", "viewer-password");

        String body = mvc.perform(post("/api/monitors").header("Authorization", adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(MONITOR))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        createdMonitorId = ((Number) JsonPath.read(body, "$.id")).longValue();

        mvc.perform(get("/api/monitors").header("Authorization", viewerToken))
                .andExpect(status().isOk());
        mvc.perform(get("/api/monitors/" + createdMonitorId + "/results").header("Authorization", viewerToken))
                .andExpect(status().isOk());
        mvc.perform(post("/api/monitors").header("Authorization", viewerToken)
                        .contentType(MediaType.APPLICATION_JSON).content(MONITOR))
                .andExpect(status().isForbidden());
    }

    @Test
    void healthCheckStaysOpen() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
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
