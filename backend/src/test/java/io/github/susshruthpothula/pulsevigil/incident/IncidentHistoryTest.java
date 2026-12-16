package io.github.susshruthpothula.pulsevigil.incident;

import static io.github.susshruthpothula.pulsevigil.check.CheckStatus.DOWN;
import static io.github.susshruthpothula.pulsevigil.check.CheckStatus.UP;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import io.github.susshruthpothula.pulsevigil.check.CheckResult;
import io.github.susshruthpothula.pulsevigil.check.CheckResultRepository;
import io.github.susshruthpothula.pulsevigil.check.CheckStatus;
import io.github.susshruthpothula.pulsevigil.common.NotFoundException;
import io.github.susshruthpothula.pulsevigil.incident.IncidentService.Change;
import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindow;
import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindowRepository;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import io.github.susshruthpothula.pulsevigil.quorum.VoteState;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

@SpringBootTest(properties = "pulsevigil.regions=eu-test,us-test,ap-test")
class IncidentHistoryTest {

    private static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");

    @Autowired
    private IncidentService service;

    @Autowired
    private IncidentRepository incidents;

    @Autowired
    private IncidentEventStore history;

    @Autowired
    private CheckResultRepository results;

    @Autowired
    private MonitorRepository monitors;

    @Autowired
    private MaintenanceWindowRepository maintenance;

    @Autowired
    private JdbcTemplate jdbc;

    private Monitor monitor;
    private final List<Long> windows = new ArrayList<>();

    @BeforeEach
    void setUp() {
        monitor = monitors.save(new Monitor("Example", MonitorType.HTTP, "https://example.com", 60, 5000, null, true));
    }

    @AfterEach
    void tearDown() {
        maintenance.deleteAllById(windows);
        monitors.deleteById(monitor.getId());
    }

    @Test
    void openingRecordsTheQuorumAndEveryRegionsVote() {
        long window = IncidentService.windowFor(monitor).toSeconds();
        result("eu-test", DOWN, NOW, 20, "Timed out after 5000 ms");
        result("us-test", DOWN, NOW, 10, "Connection refused");
        result("ap-test", UP, NOW, (int) window + 5, null);

        assertThat(service.evaluate(monitor, NOW)).isEqualTo(Change.OPENED);

        IncidentEventResponse opened = onlyEvent();
        assertThat(opened.kind()).isEqualTo(IncidentEventKind.OPENED);
        assertThat(opened.at()).isEqualTo(NOW);
        assertThat(opened.upRegions()).isZero();
        assertThat(opened.downRegions()).isEqualTo(2);
        assertThat(opened.requiredRegions()).isEqualTo(2);
        assertThat(opened.windowMs()).isEqualTo(IncidentService.windowFor(monitor).toMillis());
        assertThat(opened.actor()).isNull();
        assertThat(opened.backfilled()).isFalse();
        assertThat(opened.votes()).extracting(RecordedVote::region, RecordedVote::state, RecordedVote::status,
                        RecordedVote::checkedAt, RecordedVote::error)
                .containsExactly(
                        tuple("eu-test", VoteState.DOWN, DOWN, NOW.minusSeconds(20), "Timed out after 5000 ms"),
                        tuple("us-test", VoteState.DOWN, DOWN, NOW.minusSeconds(10), "Connection refused"),
                        tuple("ap-test", VoteState.STALE, UP, NOW.minusSeconds(window + 5), null));
    }

    @Test
    void aRegionWithNothingInTheLookbackIsRecordedAsNoData() {
        long lookback = IncidentService.lookbackFor(monitor).toSeconds();
        result("eu-test", DOWN, NOW, 20, "Connection refused");
        result("us-test", DOWN, NOW, 10, "Connection refused");
        result("ap-test", UP, NOW, (int) lookback + 5, null);

        service.evaluate(monitor, NOW);

        assertThat(onlyEvent().votes()).last().isEqualTo(RecordedVote.noData("ap-test"));
    }

    @Test
    void theSnapshotTakesTheLatestResultOfEachRegion() {
        result("eu-test", UP, NOW, 50, null);
        result("eu-test", DOWN, NOW, 20, "Connection refused");
        result("us-test", DOWN, NOW, 10, "Connection refused");
        result("ap-test", DOWN, NOW, 40, "HTTP 503");
        result("ap-test", UP, NOW, 5, null);

        service.evaluate(monitor, NOW);

        assertThat(onlyEvent().votes()).extracting(RecordedVote::state)
                .containsExactly(VoteState.DOWN, VoteState.DOWN, VoteState.UP);
        assertThat(onlyEvent().upRegions()).isEqualTo(1);
    }

    @Test
    void resolvingRecordsTheVotesThatBroughtItBack() {
        Instant up = outageThenRecovery();

        List<IncidentEventResponse> events = allEvents();
        assertThat(events).extracting(IncidentEventResponse::kind)
                .containsExactly(IncidentEventKind.OPENED, IncidentEventKind.RESOLVED);
        IncidentEventResponse resolved = events.getLast();
        assertThat(resolved.at()).isEqualTo(up);
        assertThat(resolved.upRegions()).isEqualTo(2);
        assertThat(resolved.downRegions()).isZero();
        assertThat(resolved.votes()).extracting(RecordedVote::state)
                .containsExactly(VoteState.UP, VoteState.UP, VoteState.NO_DATA);
    }

    @Test
    void reopeningRecordsAReopenedStepAtTheReopenTime() {
        Instant up = outageThenRecovery();
        Instant downAgain = up.plusSeconds(60);
        bothDown(downAgain);

        assertThat(service.evaluate(monitor, downAgain)).isEqualTo(Change.REOPENED);

        IncidentEventResponse reopened = allEvents().getLast();
        assertThat(reopened.kind()).isEqualTo(IncidentEventKind.REOPENED);
        assertThat(reopened.at()).isEqualTo(incident().getLastReopenedAt());
        assertThat(reopened.downRegions()).isEqualTo(2);
        assertThat(reopened.votes()).extracting(RecordedVote::state)
                .containsExactly(VoteState.DOWN, VoteState.DOWN, VoteState.NO_DATA);
    }

    @Test
    void acknowledgingRecordsWhoAndWhenOnlyTheFirstTime() {
        bothDown(NOW);
        service.evaluate(monitor, NOW);
        long id = incident().getId();

        service.acknowledge(id, "admin", NOW.plusSeconds(30));
        service.acknowledge(id, "someone-else", NOW.plusSeconds(40));

        IncidentEventResponse acknowledged = allEvents().getLast();
        assertThat(allEvents()).extracting(IncidentEventResponse::kind)
                .containsExactly(IncidentEventKind.OPENED, IncidentEventKind.ACKNOWLEDGED);
        assertThat(acknowledged.at()).isEqualTo(NOW.plusSeconds(30));
        assertThat(acknowledged.actor()).isEqualTo("admin");
        assertThat(acknowledged.votes()).isNull();
        assertThat(acknowledged.downRegions()).isNull();
    }

    @Test
    void suppressedAndUnchangedChecksRecordNothing() {
        result("eu-test", DOWN, NOW, 20, "Connection refused");
        result("us-test", UP, NOW, 10, null);
        result("ap-test", UP, NOW, 5, null);
        assertThat(service.evaluate(monitor, NOW)).isEqualTo(Change.NONE);

        Instant later = NOW.plusSeconds(300);
        windows.add(maintenance.saveAndFlush(new MaintenanceWindow("Upgrade", later.minusSeconds(600),
                later.plusSeconds(600), List.of(monitor.getId()), "admin")).getId());
        bothDown(later);
        assertThat(service.evaluate(monitor, later)).isEqualTo(Change.SUPPRESSED);

        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM incident_events e JOIN incidents i ON i.id = e.incident_id
                WHERE i.monitor_id = ?
                """, Long.class, monitor.getId())).isZero();
    }

    @Test
    void manyDetectorsOpeningAtOnceLeaveOneIncidentAndOneStep() throws Exception {
        bothDown(NOW);

        List<Throwable> failures = race(8, () -> service.evaluate(monitor, NOW));

        assertThat(failures).allSatisfy(failure -> assertThat(failure).isInstanceOf(DataIntegrityViolationException.class));
        assertThat(incidents.findByMonitorIdOrderByStartedAtDescIdDesc(monitor.getId(),
                PageRequest.of(0, 10))).hasSize(1);
        assertThat(allEvents()).extracting(IncidentEventResponse::kind).containsExactly(IncidentEventKind.OPENED);
    }

    @Test
    void manyDetectorsResolvingAtOnceLeaveOneResolvedStep() throws Exception {
        bothDown(NOW);
        service.evaluate(monitor, NOW);
        Instant up = NOW.plusSeconds(300);
        bothUp(up);

        List<Throwable> failures = race(8, () -> service.evaluate(monitor, up));

        assertThat(failures).allSatisfy(failure ->
                assertThat(failure).isInstanceOf(ObjectOptimisticLockingFailureException.class));
        assertThat(allEvents()).extracting(IncidentEventResponse::kind)
                .containsExactly(IncidentEventKind.OPENED, IncidentEventKind.RESOLVED);
    }

    @Test
    void manyAdminsAcknowledgingAtOnceLeaveOneAcknowledgedStep() throws Exception {
        bothDown(NOW);
        service.evaluate(monitor, NOW);
        long id = incident().getId();

        List<Throwable> failures = race(8, () -> service.acknowledge(id, "admin", NOW.plusSeconds(30)));

        assertThat(failures).allSatisfy(failure ->
                assertThat(failure).isInstanceOf(ObjectOptimisticLockingFailureException.class));
        assertThat(allEvents()).extracting(IncidentEventResponse::kind)
                .containsExactly(IncidentEventKind.OPENED, IncidentEventKind.ACKNOWLEDGED);
    }

    @Test
    void detailListsStepsOldestFirstWithIdBreakingTies() {
        Incident incident = incidents.saveAndFlush(new Incident(monitor.getId(), NOW, 2, 2, null));
        history.record(incident.getId(), IncidentEventKind.OPENED, NOW, 0, 2, 2, 125_000L, null, null);
        history.record(incident.getId(), IncidentEventKind.ACKNOWLEDGED, NOW, null, null, null, null, null, "admin");
        history.record(incident.getId(), IncidentEventKind.RESOLVED, NOW.minusSeconds(1), 3, 0, 2, 125_000L, null,
                null);

        IncidentDetailResponse detail = service.detail(incident.getId());

        assertThat(detail.events()).extracting(IncidentEventResponse::kind).containsExactly(
                IncidentEventKind.RESOLVED, IncidentEventKind.OPENED, IncidentEventKind.ACKNOWLEDGED);
        assertThat(detail.incident().id()).isEqualTo(incident.getId());
        assertThat(detail.incident().monitorName()).isEqualTo("Example");
        assertThat(detail.eventsOmitted()).isZero();
        assertThat(detail.historyBackfilled()).isFalse();
        assertThat(detail.unrecordedReopens()).isZero();
    }

    @Test
    void detailKeepsTheNewest500AndCountsTheRest() {
        Incident incident = incidents.saveAndFlush(new Incident(monitor.getId(), NOW, 2, 2, null));
        int total = IncidentService.MAX_EVENTS + 3;
        for (int i = 0; i < total; i++) {
            IncidentEventKind kind = i % 2 == 0 ? IncidentEventKind.RESOLVED : IncidentEventKind.REOPENED;
            history.record(incident.getId(), kind, NOW.plusSeconds(i), 2, 1, 2, 125_000L, null, null);
        }

        IncidentDetailResponse detail = service.detail(incident.getId());

        assertThat(detail.events()).hasSize(IncidentService.MAX_EVENTS);
        assertThat(detail.events().getFirst().at()).isEqualTo(NOW.plusSeconds(3));
        assertThat(detail.events().getLast().at()).isEqualTo(NOW.plusSeconds(total - 1));
        assertThat(detail.eventsOmitted()).isEqualTo(3);
        assertThat(detail.historyBackfilled()).isFalse();
    }

    @Test
    void historyBeforeRecordingIsReportedEvenWhenTheBackfilledStepsAreCutOff() {
        Incident incident = new Incident(monitor.getId(), NOW, 2, 2, null);
        incident.resolve(NOW.plusSeconds(60));
        incident.reopen(NOW.plusSeconds(90), 2, 2, null);
        incident.resolve(NOW.plusSeconds(120));
        incident.reopen(NOW.plusSeconds(150), 2, 2, null);
        incident.resolve(NOW.plusSeconds(180));
        incident.reopen(NOW.plusSeconds(210), 2, 2, null);
        incident = incidents.saveAndFlush(incident);
        jdbc.update("""
                INSERT INTO incident_events (incident_id, kind, at, backfilled)
                VALUES (?, 'OPENED', ?, true)
                """, incident.getId(), Timestamp.from(NOW));
        history.record(incident.getId(), IncidentEventKind.REOPENED, NOW.plusSeconds(210), 0, 2, 2, 125_000L, null,
                null);
        for (int i = 0; i < IncidentService.MAX_EVENTS; i++) {
            history.record(incident.getId(), IncidentEventKind.RESOLVED, NOW.plusSeconds(300 + i), 2, 1, 2,
                    125_000L, null, null);
        }

        IncidentDetailResponse detail = service.detail(incident.getId());

        assertThat(detail.events()).noneMatch(IncidentEventResponse::backfilled);
        assertThat(detail.eventsOmitted()).isEqualTo(2);
        assertThat(detail.historyBackfilled()).isTrue();
        assertThat(detail.incident().reopenCount()).isEqualTo(3);
        assertThat(detail.unrecordedReopens()).isEqualTo(2);
    }

    @Test
    void unknownIncidentIsNotFound() {
        assertThatThrownBy(() -> service.detail(Long.MAX_VALUE)).isInstanceOf(NotFoundException.class);
    }

    private Instant outageThenRecovery() {
        bothDown(NOW);
        assertThat(service.evaluate(monitor, NOW)).isEqualTo(Change.OPENED);
        Instant up = NOW.plusSeconds(300);
        bothUp(up);
        assertThat(service.evaluate(monitor, up)).isEqualTo(Change.RESOLVED);
        return up;
    }

    private List<Throwable> race(int threads, Callable<?> work) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return work.call();
                }));
            }
            start.countDown();
            List<Throwable> failures = new ArrayList<>();
            for (Future<?> future : futures) {
                try {
                    future.get();
                } catch (ExecutionException e) {
                    failures.add(e.getCause());
                }
            }
            return failures;
        }
    }

    private IncidentEventResponse onlyEvent() {
        assertThat(allEvents()).hasSize(1);
        return allEvents().getFirst();
    }

    private List<IncidentEventResponse> allEvents() {
        return history.newest(incident().getId(), 100);
    }

    private Incident incident() {
        return incidents.findFirstByMonitorIdOrderByStartedAtDescIdDesc(monitor.getId()).orElseThrow();
    }

    private void bothDown(Instant now) {
        result("eu-test", DOWN, now, 20, "Connection refused");
        result("us-test", DOWN, now, 10, "Connection refused");
    }

    private void bothUp(Instant now) {
        result("eu-test", UP, now, 20, null);
        result("us-test", UP, now, 10, null);
    }

    private void result(String region, CheckStatus status, Instant now, int secondsAgo, String error) {
        results.save(new CheckResult(monitor.getId(), region, now.minusSeconds(secondsAgo), status,
                status == UP ? 100 : 5000, status == UP ? 200 : 503, error));
    }
}
