package io.github.susshruthpothula.pulsevigil.monitor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.susshruthpothula.pulsevigil.auth.Role;
import io.github.susshruthpothula.pulsevigil.auth.TokenService;
import io.github.susshruthpothula.pulsevigil.check.CheckQueue;
import io.github.susshruthpothula.pulsevigil.check.CheckSchedulingService;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = {
        "pulsevigil.queue.key=" + MonitorTimestampsTest.QUEUE_KEY,
        "pulsevigil.regions=eu-test, us-test"
})
@AutoConfigureMockMvc
class MonitorTimestampsTest {

    static final String QUEUE_KEY = "pulsevigil:checks:timestamps-test";

    private static final Instant OLD = Instant.parse("2001-02-03T04:05:06.123456Z");
    private static final Instant DUE_AT = Instant.parse("2000-01-01T00:00:50Z");
    private static final Instant NOW = Instant.parse("2000-01-01T00:01:00Z");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private TokenService tokens;

    @Autowired
    private CheckSchedulingService scheduling;

    @Autowired
    private MonitorRepository monitors;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private CheckQueue queue;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private JsonMapper json;

    private final List<Long> created = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        created.forEach(monitors::deleteById);
        redis.delete(List.of(queue.keyFor("eu-test"), queue.keyFor("us-test")));
    }

    @Test
    void schedulingTheNextCheckLeavesBothTimestampsAlone() {
        long id = dueMonitor("Scheduled");

        int queued = scheduling.queueDueChecks(NOW);

        assertThat(queued).isEqualTo(1);
        assertThat(instant("next_check_at", id)).isEqualTo(DUE_AT.plusSeconds(60));
        assertThat(instant("updated_at", id)).isEqualTo(OLD);
        assertThat(instant("created_at", id)).isEqualTo(OLD);
    }

    @Test
    void savingAgainAfterSchedulingWithoutAnEditLeavesUpdatedAtAlone() {
        long id = dueMonitor("Saved again");
        scheduling.queueDueChecks(NOW);

        Monitor loaded = monitors.findById(id).orElseThrow();
        loaded.scheduleNext(NOW.plusSeconds(600));
        monitors.saveAndFlush(loaded);

        assertThat(instant("next_check_at", id)).isEqualTo(NOW.plusSeconds(600));
        assertThat(instant("updated_at", id)).isEqualTo(OLD);
        assertThat(instant("created_at", id)).isEqualTo(OLD);
    }

    @Test
    void editingTheMonitorMovesUpdatedAtButNotCreatedAt() throws Exception {
        long id = dueMonitor("Before");
        Instant before = Instant.now().truncatedTo(ChronoUnit.MICROS);

        edit(id, body("After", false));

        assertThat(jdbc.queryForObject("SELECT name FROM monitors WHERE id = ?", String.class, id)).isEqualTo("After");
        assertThat(instant("updated_at", id)).isAfterOrEqualTo(before);
        assertThat(instant("created_at", id)).isEqualTo(OLD);
    }

    @Test
    void switchingOnlyTheStatusPageMovesUpdatedAtButNotCreatedAt() throws Exception {
        long id = dueMonitor("Status page");
        Instant before = Instant.now().truncatedTo(ChronoUnit.MICROS);

        edit(id, body("Status page", true));

        assertThat(jdbc.queryForObject("SELECT on_status_page FROM monitors WHERE id = ?", Boolean.class, id))
                .isTrue();
        assertThat(instant("updated_at", id)).isAfterOrEqualTo(before);
        assertThat(instant("created_at", id)).isEqualTo(OLD);
    }

    @Test
    void creatingSetsBothTimestampsToTheSameStoredMoment() throws Exception {
        String response = mvc.perform(post("/api/monitors")
                        .header("Authorization", admin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("Created", false)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long id = json.readTree(response).get("id").asLong();
        created.add(id);

        Instant createdAt = instant("created_at", id);
        assertThat(instant("updated_at", id)).isEqualTo(createdAt);
        assertThat(Instant.parse(json.readTree(response).get("updatedAt").asString())).isEqualTo(createdAt);
    }

    private long dueMonitor(String name) {
        Monitor monitor = new Monitor(name, MonitorType.HTTP, "https://example.com", 60, 5000, 200, true);
        monitor.scheduleNext(DUE_AT);
        long id = monitors.save(monitor).getId();
        created.add(id);
        jdbc.update("UPDATE monitors SET created_at = ?, updated_at = ? WHERE id = ?",
                Timestamp.from(OLD), Timestamp.from(OLD), id);
        return id;
    }

    private void edit(long id, String body) throws Exception {
        mvc.perform(put("/api/monitors/" + id)
                        .header("Authorization", admin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());
    }

    private String body(String name, boolean onStatusPage) {
        return """
                {"name": "%s", "type": "HTTP", "target": "https://example.com", "intervalSeconds": 60,
                 "timeoutMs": 5000, "expectedStatus": 200, "enabled": true, "onStatusPage": %s}
                """.formatted(name, onStatusPage);
    }

    private String admin() {
        return "Bearer " + tokens.issue("timestamps-test", Role.ADMIN).value();
    }

    private Instant instant(String column, long id) {
        return jdbc.queryForObject("SELECT " + column + " FROM monitors WHERE id = ?", Timestamp.class, id)
                .toInstant();
    }
}
