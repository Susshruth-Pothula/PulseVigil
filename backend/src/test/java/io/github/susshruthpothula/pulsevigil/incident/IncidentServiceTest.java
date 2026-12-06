package io.github.susshruthpothula.pulsevigil.incident;

import static io.github.susshruthpothula.pulsevigil.check.CheckStatus.DOWN;
import static io.github.susshruthpothula.pulsevigil.check.CheckStatus.UP;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import io.github.susshruthpothula.pulsevigil.check.CheckResult;
import io.github.susshruthpothula.pulsevigil.check.CheckResultRepository;
import io.github.susshruthpothula.pulsevigil.check.CheckRegions;
import io.github.susshruthpothula.pulsevigil.check.CheckStatus;
import io.github.susshruthpothula.pulsevigil.common.ConflictException;
import io.github.susshruthpothula.pulsevigil.common.NotFoundException;
import io.github.susshruthpothula.pulsevigil.incident.IncidentService.Change;
import io.github.susshruthpothula.pulsevigil.incident.IncidentService.StatusFilter;
import io.github.susshruthpothula.pulsevigil.live.LiveEvent;
import io.github.susshruthpothula.pulsevigil.live.LiveEvent.IncidentChange;
import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindow;
import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindowRepository;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import io.github.susshruthpothula.pulsevigil.quorum.OutageQuorum;
import io.github.susshruthpothula.pulsevigil.webhook.WebhookAlerts;
import io.github.susshruthpothula.pulsevigil.webhook.WebhookEvent;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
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

    @Autowired
    private MaintenanceWindowRepository maintenance;

    // 60 s interval and 5 s timeout, so results from the last 125 s count
    private Monitor monitor;
    private final List<Long> windows = new ArrayList<>();
    private final List<Long> otherMonitors = new ArrayList<>();

    @BeforeEach
    void setUp() {
        monitor = monitors.save(new Monitor("Example", MonitorType.HTTP, "https://example.com", 60, 5000, null, true));
    }

    @AfterEach
    void tearDown() {
        maintenance.deleteAllById(windows);
        otherMonitors.forEach(monitors::deleteById);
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

    // --- flap cooldown (5 minutes in application.yml)

    @Test
    void downAgainWithinTheCooldownReopensTheSameIncident() {
        Instant resolvedAt = outageThenRecovery();
        Instant downAgain = resolvedAt.plusSeconds(120);
        bothDown(downAgain, "Connection refused");

        assertThat(service.evaluate(monitor, downAgain)).isEqualTo(Change.REOPENED);

        assertThat(allIncidents()).singleElement().satisfies(incident -> {
            assertThat(incident.isOpen()).isTrue();
            assertThat(incident.getStartedAt()).isEqualTo(NOW);
            assertThat(incident.getReopenCount()).isEqualTo(1);
            assertThat(incident.getLastReopenedAt()).isEqualTo(downAgain);
            assertThat(incident.getCause()).isEqualTo("Connection refused");
        });
    }

    @Test
    void secondFlapReopensItAgain() {
        Instant resolvedAt = outageThenRecovery();
        Instant downAgain = resolvedAt.plusSeconds(60);
        bothDown(downAgain, "Connection refused");
        service.evaluate(monitor, downAgain);
        Instant upAgain = downAgain.plusSeconds(150);
        bothUp(upAgain);
        assertThat(service.evaluate(monitor, upAgain)).isEqualTo(Change.RESOLVED);
        Instant downThird = upAgain.plusSeconds(150);
        bothDown(downThird, "Timed out after 5000 ms");

        assertThat(service.evaluate(monitor, downThird)).isEqualTo(Change.REOPENED);
        assertThat(allIncidents()).singleElement().extracting(Incident::getReopenCount).isEqualTo(2);
    }

    @Test
    void downAfterTheCooldownOpensANewIncident() {
        Instant resolvedAt = outageThenRecovery();
        Instant downAgain = resolvedAt.plusSeconds(301);
        bothDown(downAgain, "Connection refused");

        assertThat(service.evaluate(monitor, downAgain)).isEqualTo(Change.OPENED);
        assertThat(allIncidents()).hasSize(2);
    }

    @Test
    void exactlyAtTheEndOfTheCooldownOpensANewIncident() {
        Instant resolvedAt = outageThenRecovery();
        Instant downAgain = resolvedAt.plus(Duration.ofMinutes(5));
        bothDown(downAgain, "Connection refused");

        assertThat(service.evaluate(monitor, downAgain)).isEqualTo(Change.OPENED);
    }

    @Test
    void unknownWithinTheCooldownDoesntReopen() {
        Instant resolvedAt = outageThenRecovery();
        Instant later = resolvedAt.plusSeconds(120);
        results.save(new CheckResult(monitor.getId(), "eu-test", later.minusSeconds(10), DOWN, 5000, null, "x"));

        assertThat(service.evaluate(monitor, later)).isEqualTo(Change.NONE);
        assertThat(allIncidents()).singleElement().extracting(Incident::isOpen).isEqualTo(false);
    }

    @Test
    void zeroCooldownNeverReopens(@Autowired IncidentRepository repo, @Autowired OutageQuorum quorum,
                                  @Autowired CheckRegions regions) {
        IncidentService noCooldown = new IncidentService(results, repo, quorum, regions, monitors, Duration.ZERO,
                noAlerts(), maintenance, event -> { });
        Instant resolvedAt = outageThenRecovery();
        Instant downAgain = resolvedAt.plusSeconds(60);
        bothDown(downAgain, "Connection refused");

        assertThat(noCooldown.evaluate(monitor, downAgain)).isEqualTo(Change.OPENED);
    }

    // another instance with a clock 3 s ahead resolved it, so resolved_at is after our now
    @Test
    void zeroCooldownDoesntReopenEvenIfResolvedAtIsAheadOfOurClock(@Autowired IncidentRepository repo,
                                                                    @Autowired OutageQuorum quorum,
                                                                    @Autowired CheckRegions regions) {
        IncidentService noCooldown = new IncidentService(results, repo, quorum, regions, monitors, Duration.ZERO,
                noAlerts(), maintenance, event -> { });
        resolvedAheadOfOurClock();
        bothDown(NOW, "Connection refused");

        assertThat(noCooldown.evaluate(monitor, NOW)).isEqualTo(Change.OPENED);
        assertThat(allIncidents()).hasSize(2);
    }

    @Test
    void withACooldownTheSameSkewReopensAtTheResolveTime() {
        Incident resolved = resolvedAheadOfOurClock();
        bothDown(NOW, "Connection refused");

        assertThat(service.evaluate(monitor, NOW)).isEqualTo(Change.REOPENED);
        // never before resolved_at, even though our clock is behind
        assertThat(openIncident().getLastReopenedAt()).isEqualTo(resolved.getResolvedAt());
    }

    @Test
    void causeIgnoresARegionThatFailedAndRecovered() {
        result("eu-test", DOWN, 8, "eu-test blip");
        result("eu-test", UP, 2, null);
        result("us-test", DOWN, 20, "Connection refused");
        result("ap-test", DOWN, 25, "Timed out after 5000 ms");

        assertThat(service.evaluate(monitor, NOW)).isEqualTo(Change.OPENED);

        // the newest error of a region that's still down, not eu-test's older failure
        assertThat(openIncident().getCause()).isEqualTo("Connection refused");
    }

    @Test
    void negativeCooldownStopsStartup(@Autowired IncidentRepository repo, @Autowired OutageQuorum quorum,
                                      @Autowired CheckRegions regions) {
        assertThatThrownBy(() -> new IncidentService(results, repo, quorum, regions, monitors, Duration.ofMinutes(-1),
                noAlerts(), maintenance, event -> { }))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void reopenedIncidentKeepsItsAcknowledgement() {
        bothDown(NOW, "Connection refused");
        service.evaluate(monitor, NOW);
        service.acknowledge(openIncident().getId(), "admin", NOW.plusSeconds(30));
        Instant up = NOW.plusSeconds(300);
        bothUp(up);
        service.evaluate(monitor, up);
        Instant downAgain = up.plusSeconds(60);
        bothDown(downAgain, "Connection refused");

        assertThat(service.evaluate(monitor, downAgain)).isEqualTo(Change.REOPENED);
        assertThat(openIncident().getAcknowledgedBy()).isEqualTo("admin");
    }

    // --- acknowledge

    @Test
    void acknowledgeAnOpenIncident() {
        Incident open = incidents.save(new Incident(monitor.getId(), NOW, 2, 2, null));

        IncidentResponse response = service.acknowledge(open.getId(), "admin", NOW.plusSeconds(30));

        assertThat(response.acknowledgedBy()).isEqualTo("admin");
        assertThat(response.acknowledgedAt()).isEqualTo(NOW.plusSeconds(30));
        assertThat(response.monitorName()).isEqualTo("Example");
        assertThat(openIncident().getAcknowledgedBy()).isEqualTo("admin");
    }

    @Test
    void acknowledgingAgainKeepsTheFirst() {
        Incident open = incidents.save(new Incident(monitor.getId(), NOW, 2, 2, null));
        service.acknowledge(open.getId(), "admin", NOW.plusSeconds(30));

        IncidentResponse response = service.acknowledge(open.getId(), "api-key:pv_abc12345", NOW.plusSeconds(90));

        assertThat(response.acknowledgedBy()).isEqualTo("admin");
        assertThat(response.acknowledgedAt()).isEqualTo(NOW.plusSeconds(30));
    }

    @Test
    void resolvedIncidentCantBeAcknowledged() {
        Incident incident = new Incident(monitor.getId(), NOW, 2, 2, null);
        incident.resolve(NOW.plusSeconds(60));
        Incident resolved = incidents.save(incident);

        assertThatThrownBy(() -> service.acknowledge(resolved.getId(), "admin", NOW.plusSeconds(90)))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void unknownIncidentIsNotFound() {
        assertThatThrownBy(() -> service.acknowledge(Long.MAX_VALUE, "admin", NOW))
                .isInstanceOf(NotFoundException.class);
    }

    // --- listing

    @Test
    void listFiltersByStatusAndNamesTheMonitor() {
        Incident old = new Incident(monitor.getId(), NOW.minusSeconds(3600), 2, 2, null);
        old.resolve(NOW.minusSeconds(3000));
        Incident resolved = incidents.save(old);
        Incident open = incidents.save(new Incident(monitor.getId(), NOW, 3, 2, "Connection refused"));

        assertThat(service.list(StatusFilter.OPEN, 500)).extracting(IncidentResponse::id)
                .contains(open.getId()).doesNotContain(resolved.getId());
        assertThat(service.list(StatusFilter.RESOLVED, 500)).extracting(IncidentResponse::id)
                .contains(resolved.getId()).doesNotContain(open.getId());
        assertThat(service.list(StatusFilter.ALL, 500))
                .filteredOn(response -> response.monitorId() == monitor.getId())
                .extracting(IncidentResponse::id, IncidentResponse::monitorName, IncidentResponse::open)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(open.getId(), "Example", true),
                        org.assertj.core.groups.Tuple.tuple(resolved.getId(), "Example", false));
    }

    @Test
    void monitorHistoryIsNewestFirstAndUnknownMonitorIsNotFound() {
        Incident first = new Incident(monitor.getId(), NOW, 2, 2, null);
        first.resolve(NOW.plusSeconds(60));
        incidents.save(first);
        incidents.save(new Incident(monitor.getId(), NOW.plusSeconds(600), 2, 2, null));

        assertThat(service.forMonitor(monitor.getId(), 10)).extracting(IncidentResponse::startedAt)
                .containsExactly(NOW.plusSeconds(600), NOW);
        assertThatThrownBy(() -> service.forMonitor(Long.MAX_VALUE, 10)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void downDuringMaintenanceOpensNothing() {
        maintenanceAround(NOW);
        bothDown(NOW, "Connection refused");

        assertThat(service.evaluate(monitor, NOW)).isEqualTo(Change.SUPPRESSED);
        assertThat(allIncidents()).isEmpty();
    }

    @Test
    void maintenanceCountsAtItsStartButNotAtItsEnd() {
        Instant end = NOW.plusSeconds(600);
        window(NOW, end);
        bothDown(NOW, "Connection refused");
        assertThat(service.evaluate(monitor, NOW)).isEqualTo(Change.SUPPRESSED);

        // still down when the window ends: the incident opens then
        bothDown(end, "Connection refused");
        assertThat(service.evaluate(monitor, end)).isEqualTo(Change.OPENED);
        assertThat(openIncident().getStartedAt()).isEqualTo(end);
    }

    @Test
    void aMonitorThatIsntInTheWindowStillOpens() {
        Monitor other = monitors.save(new Monitor("Other", MonitorType.HTTP, "https://example.org", 60, 5000, null,
                true));
        otherMonitors.add(other.getId());
        windows.add(maintenance.saveAndFlush(new MaintenanceWindow("Other upgrade", NOW.minusSeconds(600),
                NOW.plusSeconds(600), List.of(other.getId()), "admin")).getId());
        bothDown(NOW, "Connection refused");

        assertThat(service.evaluate(monitor, NOW)).isEqualTo(Change.OPENED);
    }

    @Test
    void downAgainWithinTheCooldownDuringMaintenanceDoesntReopen() {
        Instant resolvedAt = outageThenRecovery();
        Instant downAgain = resolvedAt.plusSeconds(120);
        Instant windowEnd = downAgain.plusSeconds(60);
        window(downAgain.minusSeconds(60), windowEnd);
        bothDown(downAgain, "Connection refused");

        assertThat(service.evaluate(monitor, downAgain)).isEqualTo(Change.SUPPRESSED);
        assertThat(allIncidents()).singleElement().satisfies(incident -> {
            assertThat(incident.isOpen()).isFalse();
            assertThat(incident.getReopenCount()).isZero();
        });

        // still down after the window and still within the cooldown, so the same incident comes back
        bothDown(windowEnd, "Connection refused");
        assertThat(service.evaluate(monitor, windowEnd)).isEqualTo(Change.REOPENED);
        assertThat(allIncidents()).singleElement().extracting(Incident::getReopenCount).isEqualTo(1);
    }

    @Test
    void anIncidentOpenBeforeTheWindowStaysOpenWhileStillDown() {
        incidents.save(new Incident(monitor.getId(), NOW.minusSeconds(600), 2, 2, "Connection refused"));
        maintenanceAround(NOW);
        bothDown(NOW, "Connection refused");

        assertThat(service.evaluate(monitor, NOW)).isEqualTo(Change.NONE);
        assertThat(openIncident().getStartedAt()).isEqualTo(NOW.minusSeconds(600));
    }

    @Test
    void anOpenIncidentStillResolvesDuringMaintenanceAndAlertsAboutIt(@Autowired IncidentRepository repo,
                                                                       @Autowired OutageQuorum quorum,
                                                                       @Autowired CheckRegions regions) {
        WebhookAlerts alerts = noAlerts();
        IncidentService withAlerts = new IncidentService(results, repo, quorum, regions, monitors,
                Duration.ofMinutes(5), alerts, maintenance, event -> { });
        incidents.save(new Incident(monitor.getId(), NOW.minusSeconds(600), 2, 2, "Connection refused"));
        maintenanceAround(NOW);
        bothUp(NOW);

        assertThat(withAlerts.evaluate(monitor, NOW)).isEqualTo(Change.RESOLVED);

        assertThat(allIncidents()).singleElement().extracting(Incident::isOpen).isEqualTo(false);
        verify(alerts).incidentChanged(eq(WebhookEvent.RESOLVED), any(Incident.class), any(Monitor.class), eq(NOW));
    }

    private void window(Instant startsAt, Instant endsAt) {
        windows.add(maintenance.saveAndFlush(new MaintenanceWindow("Upgrade", startsAt, endsAt,
                List.of(monitor.getId()), "admin")).getId());
    }

    private void maintenanceAround(Instant at) {
        window(at.minusSeconds(600), at.plusSeconds(600));
    }

    // DOWN at NOW, UP five minutes later. Returns when it was resolved.
    // dashboards hear about every real change, NONE and repeated acknowledgements send nothing
    @Test
    void incidentChangesArePublishedForDashboards(@Autowired IncidentRepository repo, @Autowired OutageQuorum quorum,
                                                  @Autowired CheckRegions regions) {
        List<Object> published = new ArrayList<>();
        IncidentService recording = new IncidentService(results, repo, quorum, regions, monitors,
                Duration.ofMinutes(5), noAlerts(), maintenance, published::add);

        bothDown(NOW, "Connection refused");
        assertThat(recording.evaluate(monitor, NOW)).isEqualTo(Change.OPENED);
        assertThat(recording.evaluate(monitor, NOW.plusSeconds(5))).isEqualTo(Change.NONE);
        long id = openIncident().getId();
        recording.acknowledge(id, "admin", NOW.plusSeconds(10));
        recording.acknowledge(id, "admin", NOW.plusSeconds(11));
        Instant up = NOW.plusSeconds(60);
        bothUp(up);
        assertThat(recording.evaluate(monitor, up)).isEqualTo(Change.RESOLVED);
        Instant downAgain = up.plusSeconds(60);
        bothDown(downAgain, "Connection refused");
        assertThat(recording.evaluate(monitor, downAgain)).isEqualTo(Change.REOPENED);

        long monitorId = monitor.getId();
        assertThat(published).containsExactly(
                new LiveEvent.IncidentChanged(id, monitorId, IncidentChange.OPENED),
                new LiveEvent.IncidentChanged(id, monitorId, IncidentChange.ACKNOWLEDGED),
                new LiveEvent.IncidentChanged(id, monitorId, IncidentChange.RESOLVED),
                new LiveEvent.IncidentChanged(id, monitorId, IncidentChange.REOPENED));
    }

    private Instant outageThenRecovery() {
        bothDown(NOW, "Timed out after 5000 ms");
        assertThat(service.evaluate(monitor, NOW)).isEqualTo(Change.OPENED);
        Instant up = NOW.plusSeconds(300);
        bothUp(up);
        assertThat(service.evaluate(monitor, up)).isEqualTo(Change.RESOLVED);
        return up;
    }

    private Incident resolvedAheadOfOurClock() {
        Incident incident = new Incident(monitor.getId(), NOW.minusSeconds(300), 2, 2, null);
        incident.resolve(NOW.plusSeconds(3));
        return incidents.saveAndFlush(incident);
    }

    private void bothDown(Instant now, String error) {
        results.save(new CheckResult(monitor.getId(), "eu-test", now.minusSeconds(20), DOWN, 5000, null, error));
        results.save(new CheckResult(monitor.getId(), "us-test", now.minusSeconds(10), DOWN, 5000, null, error));
    }

    private void bothUp(Instant now) {
        results.save(new CheckResult(monitor.getId(), "eu-test", now.minusSeconds(20), UP, 100, 200, null));
        results.save(new CheckResult(monitor.getId(), "us-test", now.minusSeconds(10), UP, 100, 200, null));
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
        return incidents.findByMonitorIdOrderByStartedAtDescIdDesc(monitor.getId(), PageRequest.of(0, 10));
    }

    // services built by hand here aren't Spring proxies, so there's no transaction for the real alerts to join.
    // Webhook alerts have their own tests in the webhook package.
    private static WebhookAlerts noAlerts() {
        return mock(WebhookAlerts.class);
    }
}
