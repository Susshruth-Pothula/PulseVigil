package io.github.susshruthpothula.pulsevigil.incident;

import static io.github.susshruthpothula.pulsevigil.check.CheckStatus.DOWN;
import static io.github.susshruthpothula.pulsevigil.check.CheckStatus.UP;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import io.github.susshruthpothula.pulsevigil.check.CheckResult;
import io.github.susshruthpothula.pulsevigil.check.CheckResultRepository;
import io.github.susshruthpothula.pulsevigil.check.CheckStatus;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import io.github.susshruthpothula.pulsevigil.webhook.WebhookAlerts;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@SpringBootTest(properties = "pulsevigil.regions=eu-test,us-test,ap-test")
class IncidentHistoryRollbackTest {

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
    private JdbcTemplate jdbc;

    @MockitoSpyBean
    private IncidentEventStore history;

    @MockitoBean
    private WebhookAlerts alerts;

    private Monitor monitor;

    @BeforeEach
    void setUp() {
        monitor = monitors.save(new Monitor("Example", MonitorType.HTTP, "https://example.com", 60, 5000, null, true));
    }

    @AfterEach
    void tearDown() {
        monitors.deleteById(monitor.getId());
        reset(history, alerts);
    }

    @Test
    void aFailedOpenedStepLeavesNoIncident() {
        bothAt(DOWN, NOW);
        failRecording();

        assertThatThrownBy(() -> service.evaluate(monitor, NOW)).isInstanceOf(DataAccessResourceFailureException.class);

        assertThat(incidents.findFirstByMonitorIdOrderByStartedAtDescIdDesc(monitor.getId())).isEmpty();
    }

    @Test
    void aFailedResolvedStepLeavesTheIncidentOpen() {
        bothAt(DOWN, NOW);
        service.evaluate(monitor, NOW);
        Instant up = NOW.plusSeconds(300);
        bothAt(UP, up);
        failRecording();

        assertThatThrownBy(() -> service.evaluate(monitor, up)).isInstanceOf(DataAccessResourceFailureException.class);

        assertThat(incidents.findByMonitorIdAndResolvedAtIsNull(monitor.getId())).isPresent();
    }

    @Test
    void aFailedAcknowledgedStepLeavesTheIncidentUnacknowledged() {
        bothAt(DOWN, NOW);
        service.evaluate(monitor, NOW);
        long id = incidents.findByMonitorIdAndResolvedAtIsNull(monitor.getId()).orElseThrow().getId();
        failRecording();

        assertThatThrownBy(() -> service.acknowledge(id, "admin", NOW.plusSeconds(30)))
                .isInstanceOf(DataAccessResourceFailureException.class);

        Incident incident = incidents.findById(id).orElseThrow();
        assertThat(incident.isAcknowledged()).isFalse();
        assertThat(incident.getAcknowledgedBy()).isNull();
    }

    @Test
    void aFailureAfterTheStepRemovesTheStepToo() {
        bothAt(DOWN, NOW);
        long before = newestEventId();
        doThrow(new DataAccessResourceFailureException("queue down")).when(alerts)
                .incidentChanged(any(), any(), any(), any());

        assertThatThrownBy(() -> service.evaluate(monitor, NOW)).isInstanceOf(DataAccessResourceFailureException.class);

        assertThat(incidents.findFirstByMonitorIdOrderByStartedAtDescIdDesc(monitor.getId())).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM incident_events WHERE id > ?", Long.class, before))
                .isZero();
    }

    private long newestEventId() {
        return jdbc.queryForObject("SELECT coalesce(max(id), 0) FROM incident_events", Long.class);
    }

    private void failRecording() {
        doThrow(new DataAccessResourceFailureException("disk full")).when(history)
                .record(anyLong(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    private void bothAt(CheckStatus status, Instant now) {
        results.save(new CheckResult(monitor.getId(), "eu-test", now.minusSeconds(20), status, 100, null, null));
        results.save(new CheckResult(monitor.getId(), "us-test", now.minusSeconds(10), status, 100, null, null));
    }
}
