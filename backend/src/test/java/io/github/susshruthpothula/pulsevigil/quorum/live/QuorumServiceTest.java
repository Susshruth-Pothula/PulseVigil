package io.github.susshruthpothula.pulsevigil.quorum.live;

import static io.github.susshruthpothula.pulsevigil.check.CheckStatus.DOWN;
import static io.github.susshruthpothula.pulsevigil.check.CheckStatus.UP;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.susshruthpothula.pulsevigil.check.CheckResult;
import io.github.susshruthpothula.pulsevigil.check.CheckResultRepository;
import io.github.susshruthpothula.pulsevigil.check.CheckStatus;
import io.github.susshruthpothula.pulsevigil.common.NotFoundException;
import io.github.susshruthpothula.pulsevigil.incident.Incident;
import io.github.susshruthpothula.pulsevigil.incident.IncidentRepository;
import io.github.susshruthpothula.pulsevigil.incident.IncidentService;
import io.github.susshruthpothula.pulsevigil.incident.IncidentService.Change;
import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindow;
import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindowRepository;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import io.github.susshruthpothula.pulsevigil.quorum.QuorumDecision.Verdict;
import io.github.susshruthpothula.pulsevigil.quorum.live.QuorumResponses.MonitorQuorum;
import io.github.susshruthpothula.pulsevigil.quorum.live.QuorumResponses.QuorumPage;
import io.github.susshruthpothula.pulsevigil.quorum.live.QuorumResponses.RegionVote;
import io.github.susshruthpothula.pulsevigil.quorum.live.QuorumResponses.VoteState;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = "pulsevigil.regions=eu-test,us-test,ap-test")
class QuorumServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-15T14:06:00Z");

    @Autowired
    private QuorumService service;

    @Autowired
    private IncidentService incidentService;

    @Autowired
    private MonitorRepository monitors;

    @Autowired
    private CheckResultRepository results;

    @Autowired
    private IncidentRepository incidents;

    @Autowired
    private MaintenanceWindowRepository maintenance;

    private Monitor monitor;
    private final List<Long> created = new ArrayList<>();
    private final List<Long> windows = new ArrayList<>();

    @BeforeEach
    void setUp() {
        monitor = monitor(true);
    }

    @AfterEach
    void tearDown() {
        maintenance.deleteAllById(windows);
        created.forEach(monitors::deleteById);
    }

    @Test
    void eachRegionGetsItsLatestResult() {
        result(monitor, "eu-test", DOWN, 100, "Connection refused");
        result(monitor, "eu-test", UP, 40, null);
        result(monitor, "us-test", DOWN, 10, "HTTP 503");

        MonitorQuorum quorum = single();

        assertThat(vote(quorum, "eu-test").state()).isEqualTo(VoteState.UP);
        assertThat(vote(quorum, "eu-test").checkedAt()).isEqualTo(NOW.minusSeconds(40));
        assertThat(vote(quorum, "us-test").state()).isEqualTo(VoteState.DOWN);
        assertThat(vote(quorum, "us-test").error()).isEqualTo("HTTP 503");
        assertThat(quorum.votes()).extracting(RegionVote::region).containsExactly("eu-test", "us-test", "ap-test");
    }

    @Test
    void aResultOlderThanTheWindowIsStaleAndDoesNotVote() {
        long window = IncidentService.windowFor(monitor).toSeconds();
        result(monitor, "eu-test", DOWN, 10, "HTTP 503");
        result(monitor, "us-test", DOWN, (int) window + 5, "HTTP 503");
        result(monitor, "ap-test", UP, 10, null);

        MonitorQuorum quorum = single();

        RegionVote stale = vote(quorum, "us-test");
        assertThat(stale.state()).isEqualTo(VoteState.STALE);
        assertThat(stale.status()).isEqualTo(DOWN);
        assertThat(stale.checkedAt()).isEqualTo(NOW.minusSeconds(window + 5));
        assertThat(quorum.downRegions()).isEqualTo(1);
        assertThat(quorum.verdict()).isEqualTo(Verdict.UNKNOWN);
    }

    @Test
    void aRegionWithNothingRecentHasNoData() {
        long lookback = QuorumService.lookbackFor(monitor).toSeconds();
        result(monitor, "eu-test", UP, 10, null);
        result(monitor, "ap-test", UP, (int) lookback + 5, null);

        MonitorQuorum quorum = single();

        assertThat(vote(quorum, "us-test")).isEqualTo(RegionVote.noData("us-test"));
        assertThat(vote(quorum, "ap-test")).isEqualTo(RegionVote.noData("ap-test"));
        assertThat(quorum.situation()).isEqualTo(QuorumSituation.NOT_ENOUGH_DATA);
    }

    @Test
    void resultsFromRegionsThatAreNotConfiguredAreIgnored() {
        result(monitor, "local", DOWN, 10, "Connection refused");
        result(monitor, "eu-test", UP, 10, null);

        MonitorQuorum quorum = single();

        assertThat(quorum.votes()).extracting(RegionVote::region).doesNotContain("local");
        assertThat(quorum.downRegions()).isZero();
    }

    @Test
    void majorityDownWithoutAnIncidentSaysPendingAndTheDetectorThenOpensOne() {
        twoDown();

        MonitorQuorum quorum = single();

        assertThat(quorum.verdict()).isEqualTo(Verdict.DOWN);
        assertThat(quorum.situation()).isEqualTo(QuorumSituation.DOWN_INCIDENT_PENDING);
        assertThat(quorum.incident()).isNull();
        assertThat(incidentService.evaluate(monitor, NOW)).isEqualTo(Change.OPENED);
        assertThat(single().situation()).isEqualTo(QuorumSituation.INCIDENT_OPEN);
    }

    @Test
    void majorityDownInsideTheCooldownSaysReopenAndTheDetectorReopens() {
        Incident earlier = new Incident(monitor.getId(), NOW.minusSeconds(400), 2, 2, null);
        earlier.resolve(NOW.minusSeconds(60));
        earlier = incidents.saveAndFlush(earlier);
        twoDown();

        MonitorQuorum quorum = single();

        assertThat(quorum.situation()).isEqualTo(QuorumSituation.DOWN_REOPEN_PENDING);
        assertThat(quorum.incident().id()).isEqualTo(earlier.getId());
        assertThat(quorum.incident().open()).isFalse();
        assertThat(quorum.canReopenUntil()).isEqualTo(NOW.minusSeconds(60).plus(incidentService.flapCooldown()));
        assertThat(incidentService.evaluate(monitor, NOW)).isEqualTo(Change.REOPENED);
    }

    @Test
    void majorityDownDuringMaintenanceSaysSuppressedAndTheDetectorSuppresses() {
        window(monitor, NOW.minusSeconds(600), NOW.plusSeconds(600));
        twoDown();

        MonitorQuorum quorum = single();

        assertThat(quorum.inMaintenance()).isTrue();
        assertThat(quorum.situation()).isEqualTo(QuorumSituation.DOWN_SUPPRESSED_BY_MAINTENANCE);
        assertThat(incidentService.evaluate(monitor, NOW)).isEqualTo(Change.SUPPRESSED);
    }

    @Test
    void majorityUpWithAnOpenIncidentSaysResolvePendingAndTheDetectorResolves() {
        Incident open = incidents.saveAndFlush(new Incident(monitor.getId(), NOW.minusSeconds(300), 2, 2, "HTTP 503"));
        result(monitor, "eu-test", UP, 20, null);
        result(monitor, "us-test", UP, 10, null);

        MonitorQuorum quorum = single();

        assertThat(quorum.situation()).isEqualTo(QuorumSituation.UP_RESOLVE_PENDING);
        assertThat(quorum.incident().id()).isEqualTo(open.getId());
        assertThat(quorum.incident().open()).isTrue();
        assertThat(incidentService.evaluate(monitor, NOW)).isEqualTo(Change.RESOLVED);
    }

    @Test
    void oneRegionDownOnItsOwnIsUpAndTheDetectorDoesNothing() {
        result(monitor, "eu-test", DOWN, 20, "HTTP 503");
        result(monitor, "us-test", UP, 10, null);
        result(monitor, "ap-test", UP, 10, null);

        MonitorQuorum quorum = single();

        assertThat(quorum.situation()).isEqualTo(QuorumSituation.UP);
        assertThat(quorum.downRegions()).isEqualTo(1);
        assertThat(quorum.requiredRegions()).isEqualTo(2);
        assertThat(incidentService.evaluate(monitor, NOW)).isEqualTo(Change.NONE);
    }

    @Test
    void pausedMonitorIsPaused() {
        Monitor paused = monitor(false);
        result(paused, "eu-test", DOWN, 20, "HTTP 503");
        result(paused, "us-test", DOWN, 10, "HTTP 503");

        assertThat(service.forMonitor(paused.getId(), NOW).monitor().situation()).isEqualTo(QuorumSituation.PAUSED);
    }

    @Test
    void unknownMonitorIsNotFound() {
        assertThatThrownBy(() -> service.forMonitor(Long.MAX_VALUE, NOW)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void everyMonitorInAPageIsJudgedAtTheSameMoment() {
        Monitor second = monitor(true);
        result(second, "eu-test", DOWN, 20, "HTTP 503");
        result(second, "us-test", DOWN, 10, "HTTP 503");
        result(monitor, "eu-test", UP, 10, null);
        result(monitor, "us-test", UP, 10, null);

        QuorumPage page = service.page(monitor.getId() - 1, 100, NOW);

        assertThat(page.evaluatedAt()).isEqualTo(NOW);
        assertThat(page.regions()).containsExactly("eu-test", "us-test", "ap-test");
        Map<Long, MonitorQuorum> byId = new HashMap<>();
        page.monitors().forEach(quorum -> byId.put(quorum.monitorId(), quorum));
        assertThat(byId.get(monitor.getId()).verdict()).isEqualTo(Verdict.UP);
        assertThat(byId.get(second.getId()).verdict()).isEqualTo(Verdict.DOWN);
    }

    @Test
    void pagesFollowEachOtherByMonitorId() {
        Monitor second = monitor(true);
        Monitor third = monitor(true);
        long before = monitor.getId() - 1;

        QuorumPage first = service.page(before, 2, NOW);
        assertThat(first.monitors()).extracting(MonitorQuorum::monitorId).containsExactly(monitor.getId(), second.getId());
        assertThat(first.nextAfter()).isEqualTo(second.getId());

        QuorumPage next = service.page(first.nextAfter(), 2, NOW);
        assertThat(next.monitors()).extracting(MonitorQuorum::monitorId).startsWith(third.getId());
    }

    @Test
    void lastPageHasNoNextAfter() {
        QuorumPage page = service.page(monitor.getId() - 1, 100, NOW);

        assertThat(page.nextAfter()).isNull();
    }

    @Test
    void limitIsKeptBetweenOneAndTheMaximum() {
        monitor(true);
        monitor(true);
        long before = monitor.getId() - 1;

        assertThat(service.page(before, 0, NOW).monitors()).hasSize(1);
        assertThat(service.page(before, -5, NOW).monitors()).hasSize(1);
        assertThat(service.page(before, 10_000, NOW).monitors()).hasSizeLessThanOrEqualTo(QuorumService.MAX_LIMIT);
    }

    @Test
    void emptyPageIsFine() {
        QuorumPage page = service.page(Long.MAX_VALUE - 1, 10, NOW);

        assertThat(page.monitors()).isEmpty();
        assertThat(page.nextAfter()).isNull();
    }

    private MonitorQuorum single() {
        return service.forMonitor(monitor.getId(), NOW).monitor();
    }

    private static RegionVote vote(MonitorQuorum quorum, String region) {
        return quorum.votes().stream().filter(vote -> vote.region().equals(region)).findFirst().orElseThrow();
    }

    private void twoDown() {
        result(monitor, "eu-test", DOWN, 20, "HTTP 503");
        result(monitor, "us-test", DOWN, 10, "HTTP 503");
        result(monitor, "ap-test", UP, 10, null);
    }

    private Monitor monitor(boolean enabled) {
        Monitor saved = monitors.save(new Monitor("Quorum test", MonitorType.HTTP, "https://example.com", 30, 5000,
                null, enabled));
        created.add(saved.getId());
        return saved;
    }

    private void result(Monitor target, String region, CheckStatus status, int secondsAgo, String error) {
        results.save(new CheckResult(target.getId(), region, NOW.minusSeconds(secondsAgo), status,
                status == UP ? 120 : 40, status == UP ? 200 : 503, error));
    }

    private void window(Monitor target, Instant startsAt, Instant endsAt) {
        windows.add(maintenance.saveAndFlush(new MaintenanceWindow("Upgrade", startsAt, endsAt,
                List.of(target.getId()), "admin")).getId());
    }
}
