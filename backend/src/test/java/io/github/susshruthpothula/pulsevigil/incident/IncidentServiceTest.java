package io.github.susshruthpothula.pulsevigil.incident;

import static io.github.susshruthpothula.pulsevigil.check.CheckStatus.DOWN;
import static io.github.susshruthpothula.pulsevigil.check.CheckStatus.UP;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.susshruthpothula.pulsevigil.check.CheckResult;
import io.github.susshruthpothula.pulsevigil.check.CheckResultRepository;
import io.github.susshruthpothula.pulsevigil.check.CheckStatus;
import io.github.susshruthpothula.pulsevigil.incident.IncidentService.Change;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;

@SpringBootTest(properties = "pulsevigil.regions=eu-test,us-test,ap-test")
class IncidentServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");

    @Autowired
    private IncidentService service;

    @Autowired
    private IncidentRepository incidents;

    @Autowired
    private CheckResultRepository results;

    @Autowired
    private MonitorRepository monitors;

    // 60 s interval and 5 s timeout, so results from the last 125 s count
    private Monitor monitor;

    @BeforeEach
    void setUp() {
        monitor = monitors.save(new Monitor("Example", MonitorType.HTTP, "https://example.com", 60, 5000, null, true));
    }

    @AfterEach
    void tearDown() {
        // results and incidents go with the monitor through ON DELETE CASCADE
        monitors.deleteById(monitor.getId());
    }

    @Test
    void majorityDownOpensAnIncident() {
        result("eu-test", DOWN, 20, "Timed out after 5000 ms");
        result("us-test", DOWN, 10, "Connection refused");
        result("ap-test", UP, 5, null);

        assertThat(service.evaluate(monitor, NOW)).isEqualTo(Change.OPENED);

        Incident incident = openIncident();
        assertThat(incident.getStartedAt()).isEqualTo(NOW);
        assertThat(incident.getDownRegions()).isEqualTo(2);
        assertThat(incident.getRequiredRegions()).isEqualTo(2);
        assertThat(incident.getCause()).isEqualTo("Connection refused");
    }

    @Test
    void oneRegionDownOnItsOwnOpensNothing() {
        result("eu-test", UP, 20, null);
        result("us-test", DOWN, 10, "Connection refused");
        result("ap-test", UP, 5, null);

        assertThat(service.evaluate(monitor, NOW)).isEqualTo(Change.NONE);
        assertThat(allIncidents()).isEmpty();
    }

    @Test
    void notEnoughRegionsReportingOpensNothing() {
        result("eu-test", DOWN, 20, "Connection refused");
        result("us-test", UP, 10, null);

        assertThat(service.evaluate(monitor, NOW)).isEqualTo(Change.NONE);
        assertThat(allIncidents()).isEmpty();
    }

    @Test
    void stillDownKeepsTheSameIncident() {
        result("eu-test", DOWN, 20, "Connection refused");
        result("us-test", DOWN, 10, "Connection refused");

        assertThat(service.evaluate(monitor, NOW)).isEqualTo(Change.OPENED);
        assertThat(service.evaluate(monitor, NOW.plusSeconds(10))).isEqualTo(Change.NONE);
        assertThat(allIncidents()).hasSize(1);
    }

    @Test
    void majorityUpResolvesTheOpenIncident() {
        incidents.save(new Incident(monitor.getId(), NOW.minusSeconds(600), 2, 2, "Connection refused"));
        result("eu-test", UP, 20, null);
        result("us-test", UP, 10, null);
        result("ap-test", DOWN, 5, "Connection refused");

        assertThat(service.evaluate(monitor, NOW)).isEqualTo(Change.RESOLVED);

        assertThat(allIncidents()).singleElement().satisfies(incident -> {
            assertThat(incident.isOpen()).isFalse();
            assertThat(incident.getResolvedAt()).isEqualTo(NOW);
        });
    }

    // e.g. two agents are down: we can't say it recovered, so the incident stays open
    @Test
    void unknownLeavesAnOpenIncidentOpen() {
        incidents.save(new Incident(monitor.getId(), NOW.minusSeconds(600), 2, 2, null));
        result("eu-test", UP, 10, null);

        assertThat(service.evaluate(monitor, NOW)).isEqualTo(Change.NONE);
        assertThat(openIncident()).isNotNull();
    }

    @Test
    void resultsOlderThanTheWindowDontCount() {
        result("eu-test", DOWN, 130, "Connection refused");
        result("us-test", DOWN, 126, "Connection refused");
        result("ap-test", DOWN, 200, "Connection refused");

        assertThat(service.evaluate(monitor, NOW)).isEqualTo(Change.NONE);
    }

    @Test
    void causeComesFromAConfiguredRegion() {
        result("eu-test", DOWN, 20, "Timed out after 5000 ms");
        result("us-test", DOWN, 15, "Connection refused");
        result("local", DOWN, 5, "old error from before the agents");

        service.evaluate(monitor, NOW);

        assertThat(openIncident().getCause()).isEqualTo("Connection refused");
    }

    @Test
    void outageRecoveryAndNextOutageAreTwoIncidents() {
        result("eu-test", DOWN, 20, "Connection refused");
        result("us-test", DOWN, 10, "Connection refused");
        assertThat(service.evaluate(monitor, NOW)).isEqualTo(Change.OPENED);

        Instant later = NOW.plusSeconds(300);
        result("eu-test", UP, later, 20);
        result("us-test", UP, later, 10);
        assertThat(service.evaluate(monitor, later)).isEqualTo(Change.RESOLVED);

        Instant evenLater = later.plusSeconds(300);
        result("eu-test", DOWN, evenLater, 20);
        result("ap-test", DOWN, evenLater, 10);
        assertThat(service.evaluate(monitor, evenLater)).isEqualTo(Change.OPENED);

        assertThat(allIncidents()).extracting(Incident::isOpen).containsExactly(true, false);
    }

    @Test
    void windowIsTwoIntervalsPlusTheTimeout() {
        Monitor slow = new Monitor("Slow", MonitorType.HTTP, "https://example.com", 300, 10_000, null, true);

        assertThat(IncidentService.windowFor(slow)).isEqualTo(Duration.ofSeconds(610));
        assertThat(IncidentService.windowFor(monitor)).isEqualTo(Duration.ofSeconds(125));
    }

    private void result(String region, CheckStatus status, int secondsAgo, String error) {
        results.save(new CheckResult(monitor.getId(), region, NOW.minusSeconds(secondsAgo), status,
                status == UP ? 100 : 5000, status == UP ? 200 : null, error));
    }

    private void result(String region, CheckStatus status, Instant now, int secondsAgo) {
        results.save(new CheckResult(monitor.getId(), region, now.minusSeconds(secondsAgo), status,
                100, null, status == DOWN ? "Connection refused" : null));
    }

    private Incident openIncident() {
        return incidents.findByMonitorIdAndResolvedAtIsNull(monitor.getId()).orElseThrow();
    }

    private List<Incident> allIncidents() {
        return incidents.findByMonitorIdOrderByStartedAtDesc(monitor.getId(), PageRequest.of(0, 10));
    }
}
