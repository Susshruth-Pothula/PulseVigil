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

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserRepository users;

    @Autowired
    private MonitorRepository monitors;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private User user;
    private Long createdMonitorId;

    @BeforeEach
    void setUp() {
        user = users.save(new User("login-flow-test", passwordEncoder.encode("flow-test-password")));
    }

    @AfterEach
    void tearDown() {
        users.delete(user);
        if (createdMonitorId != null) {
            monitors.deleteById(createdMonitorId);
        }
    }

    @Test
    void passwordIsStoredAsAHash() {
        String stored = users.findByUsername("login-flow-test").orElseThrow().getPasswordHash();

        assertThat(stored).isNotEqualTo("flow-test-password").startsWith("$2a$");
    }

    @Test
    void loginThenUseTheToken() throws Exception {
        String body = mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username": "Login-Flow-Test", "password": "flow-test-password"}
                                """))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(body, "$.token");

        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("login-flow-test"));
    }

    @Test
    void wrongPasswordIs401() throws Exception {
        mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username": "login-flow-test", "password": "not-the-password"}
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Invalid username or password"));
    }

    @Test
    void monitorEndpointsStillWorkWithoutAToken() throws Exception {
        mvc.perform(get("/api/monitors"))
                .andExpect(status().isOk());

        String body = mvc.perform(post("/api/monitors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "Open endpoint test", "type": "HTTP", "target": "https://example.com"}
                                """))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        createdMonitorId = ((Number) JsonPath.read(body, "$.id")).longValue();
    }
}
