package io.github.susshruthpothula.pulsevigil.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.jayway.jsonpath.JsonPath;
import io.github.susshruthpothula.pulsevigil.check.CheckResult;
import io.github.susshruthpothula.pulsevigil.check.CheckResultRepository;
import io.github.susshruthpothula.pulsevigil.check.CheckStatus;
import io.github.susshruthpothula.pulsevigil.incident.Incident;
import io.github.susshruthpothula.pulsevigil.incident.IncidentEventKind;
import io.github.susshruthpothula.pulsevigil.incident.IncidentEventStore;
import io.github.susshruthpothula.pulsevigil.incident.IncidentRepository;
import io.github.susshruthpothula.pulsevigil.incident.RecordedVote;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import io.github.susshruthpothula.pulsevigil.quorum.VoteState;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(properties = "pulsevigil.public-read.enabled=true")
@AutoConfigureMockMvc
class GuestViewTest {

    private static final String TARGET = "https://status.internal.corp:8443/health?token=s3cret-token";
    private static final String UNKNOWN_HOST = "Unknown host: status.internal.corp";
    private static final String REFUSED = "Connect to 10.20.30.40:8443 failed: Connection refused";
    private static final List<String> SECRETS = List.of("internal.corp", "s3cret", "10.20.30.40", "alice-admin");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private TokenService tokens;

    @Autowired
    private MonitorRepository monitors;

    @Autowired
    private CheckResultRepository results;

    @Autowired
    private IncidentRepository incidents;

    @Autowired
    private IncidentEventStore history;

    private Monitor monitor;
    private long incidentId;
    private Instant now;

    @BeforeEach
    void setUp() {
        now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        monitor = monitors.save(new Monitor("Guest view", MonitorType.HTTP, TARGET, 60, 5000, null, true));
        results.save(new CheckResult(monitor.getId(), "local", now.minusSeconds(20), CheckStatus.DOWN, 5000, null,
                UNKNOWN_HOST));
        results.save(new CheckResult(monitor.getId(), "local", now.minusSeconds(10), CheckStatus.DOWN, 40, null,
                REFUSED));
        Incident incident = new Incident(monitor.getId(), now.minusSeconds(5), 1, 1, UNKNOWN_HOST);
        incident.acknowledge("alice-admin", now.minusSeconds(2));
        incidentId = incidents.saveAndFlush(incident).getId();
        history.record(incidentId, IncidentEventKind.OPENED, now.minusSeconds(5), 0, 1, 1, 125_000L,
                List.of(new RecordedVote("local", VoteState.DOWN, now.minusSeconds(10), CheckStatus.DOWN, null, 40,
                        REFUSED)), null);
        history.record(incidentId, IncidentEventKind.ACKNOWLEDGED, now.minusSeconds(2), null, null, null, null, null,
                "alice-admin");
    }

    @AfterEach
    void tearDown() {
        monitors.deleteById(monitor.getId());
    }

    @Test
    void guestsSeeTheMonitorWithoutItsTarget() throws Exception {
        String one = guest(get("/api/monitors/" + monitor.getId()));
        String all = guest(get("/api/monitors"));

        assertThat(JsonPath.<String>read(one, "$.name")).isEqualTo("Guest view");
        assertThat(JsonPath.<Object>read(one, "$.target")).isNull();
        assertThat(JsonPath.<List<Object>>read(all, "$[?(@.id == " + monitor.getId() + ")].target"))
                .containsOnlyNulls();
        assertNoSecrets(one, all);
    }

    @Test
    void guestsSeeErrorCategoriesInResults() throws Exception {
        String latest = guest(get("/api/monitors/" + monitor.getId() + "/results"));
        String range = guest(get("/api/monitors/" + monitor.getId() + "/results/range")
                .param("from", now.minusSeconds(60).toString()).param("to", now.toString()));

        assertThat(JsonPath.<List<String>>read(latest, "$[*].error"))
                .containsExactly("Connection failed", "DNS lookup failed");
        assertThat(JsonPath.<List<String>>read(range, "$.results[*].error"))
                .containsExactly("DNS lookup failed", "Connection failed");
        assertNoSecrets(latest, range);
    }

    @Test
    void guestsSeeIncidentsWithoutWhoAcknowledgedThem() throws Exception {
        String list = guest(get("/api/incidents").param("limit", "500"));
        String forMonitor = guest(get("/api/monitors/" + monitor.getId() + "/incidents"));
        String detail = guest(get("/api/incidents/" + incidentId));

        String mine = "$[?(@.id == " + incidentId + ")]";
        assertThat(JsonPath.<List<String>>read(list, mine + ".cause")).containsExactly("DNS lookup failed");
        assertThat(JsonPath.<List<Object>>read(list, mine + ".acknowledgedBy")).containsOnlyNulls();
        assertThat(JsonPath.<List<String>>read(list, mine + ".acknowledgedAt")).doesNotContainNull().hasSize(1);
        assertThat(JsonPath.<Object>read(forMonitor, "$[0].acknowledgedBy")).isNull();
        assertThat(JsonPath.<String>read(forMonitor, "$[0].acknowledgedAt")).isNotNull();
        assertThat(JsonPath.<Object>read(detail, "$.incident.acknowledgedBy")).isNull();
        assertThat(JsonPath.<String>read(detail, "$.incident.acknowledgedAt")).isNotNull();
        assertThat(JsonPath.<List<Object>>read(detail, "$.events[*].actor")).containsOnlyNulls();
        assertThat(JsonPath.<List<String>>read(detail, "$.events[*].kind")).containsExactly("OPENED", "ACKNOWLEDGED");
        assertThat(JsonPath.<String>read(detail, "$.events[0].votes[0].error")).isEqualTo("Connection failed");
        assertNoSecrets(forMonitor, detail);
        assertThat(JsonPath.<List<Object>>read(list, mine).toString()).doesNotContain(SECRETS);
    }

    @Test
    void guestsSeeErrorCategoriesInTheLiveQuorum() throws Exception {
        String one = guest(get("/api/monitors/" + monitor.getId() + "/quorum"));
        String page = guest(get("/api/quorum").param("after", String.valueOf(monitor.getId() - 1))
                .param("limit", "1"));

        assertThat(JsonPath.<String>read(one, "$.monitor.votes[0].error")).isEqualTo("Connection failed");
        assertThat(JsonPath.<String>read(page, "$.monitors[0].votes[0].error")).isEqualTo("Connection failed");
        assertNoSecrets(one, page);
    }

    @Test
    void guestsSeeUptimeWhichCarriesNothingToHide() throws Exception {
        String one = guest(get("/api/monitors/" + monitor.getId() + "/uptime"));
        String all = guest(get("/api/uptime").param("window", "24h"));

        assertThat(JsonPath.<Integer>read(one, "$.monitorId")).isEqualTo(monitor.getId().intValue());
        assertThat(JsonPath.<List<String>>read(all, "$.monitors[?(@.monitorId == " + monitor.getId() + ")].name"))
                .containsExactly("Guest view");
        assertThat(JsonPath.<Double>read(one, "$.slo.target")).isEqualTo(99.9);
        assertThat(one.split("\"target\"", -1)).hasSize(2);
        for (String body : List.of(one, all)) {
            assertThat(body).doesNotContain("\"error\"", "\"cause\"", "\"actor\"", "\"acknowledgedBy\"");
        }
        assertThat(all).doesNotContain("\"target\"");
        assertNoSecrets(one, all);
    }

    @Test
    void signedInUsersStillSeeEverything() throws Exception {
        String viewer = "Bearer " + tokens.issue("someone", Role.VIEWER).value();

        String one = mvc.perform(get("/api/monitors/" + monitor.getId()).header("Authorization", viewer))
                .andReturn().getResponse().getContentAsString();
        String latest = mvc.perform(get("/api/monitors/" + monitor.getId() + "/results")
                .header("Authorization", viewer)).andReturn().getResponse().getContentAsString();
        String detail = mvc.perform(get("/api/incidents/" + incidentId).header("Authorization", viewer))
                .andReturn().getResponse().getContentAsString();
        String quorum = mvc.perform(get("/api/monitors/" + monitor.getId() + "/quorum")
                .header("Authorization", viewer)).andReturn().getResponse().getContentAsString();

        assertThat(JsonPath.<String>read(one, "$.target")).isEqualTo(TARGET);
        assertThat(JsonPath.<List<String>>read(latest, "$[*].error")).containsExactly(REFUSED, UNKNOWN_HOST);
        assertThat(JsonPath.<String>read(detail, "$.incident.cause")).isEqualTo(UNKNOWN_HOST);
        assertThat(JsonPath.<String>read(detail, "$.incident.acknowledgedBy")).isEqualTo("alice-admin");
        assertThat(JsonPath.<String>read(detail, "$.events[1].actor")).isEqualTo("alice-admin");
        assertThat(JsonPath.<String>read(detail, "$.events[0].votes[0].error")).isEqualTo(REFUSED);
        assertThat(JsonPath.<String>read(quorum, "$.monitor.votes[0].error")).isEqualTo(REFUSED);
    }

    private String guest(MockHttpServletRequestBuilder request) throws Exception {
        var response = mvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
        return response.getContentAsString();
    }

    private static void assertNoSecrets(String... bodies) {
        for (String body : bodies) {
            for (String secret : SECRETS) {
                assertThat(body).as("guest response").doesNotContain(secret);
            }
        }
    }
}
