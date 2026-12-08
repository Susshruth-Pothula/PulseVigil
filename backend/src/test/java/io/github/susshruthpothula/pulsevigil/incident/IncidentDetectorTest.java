package io.github.susshruthpothula.pulsevigil.incident;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import io.github.susshruthpothula.pulsevigil.metrics.PulsevigilMetrics;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

class IncidentDetectorTest {

    private final MonitorRepository monitors = mock(MonitorRepository.class);
    private final IncidentService service = mock(IncidentService.class,
            withSettings().defaultAnswer(invocation -> IncidentService.Change.NONE));
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final IncidentDetector detector = new IncidentDetector(monitors, service, new PulsevigilMetrics(meters));

    @Test
    void oneFailingMonitorDoesntStopTheOthers() {
        Monitor openedElsewhere = monitor("Opened elsewhere");
        Monitor broken = monitor("Broken");
        Monitor fine = monitor("Fine");
        when(monitors.findByEnabledTrueOrderByIdAsc()).thenReturn(List.of(openedElsewhere, broken, fine));
        when(service.evaluate(eq(openedElsewhere), any()))
                .thenThrow(new DataIntegrityViolationException("dup",
                        new ConstraintViolationException("insert failed", null, "uq_incidents_one_open_per_monitor")));
        when(service.evaluate(eq(broken), any())).thenThrow(new IllegalStateException("database is down"));

        detector.evaluateAll();

        verify(service).evaluate(eq(fine), any());
    }

    @Test
    void otherConstraintErrorsAreNotTakenForTheRace() {
        Monitor broken = monitor("Broken");
        Monitor fine = monitor("Fine");
        when(monitors.findByEnabledTrueOrderByIdAsc()).thenReturn(List.of(broken, fine));
        DataIntegrityViolationException foreignKey = new DataIntegrityViolationException("fk",
                new ConstraintViolationException("insert failed", null, "incidents_monitor_id_fkey"));
        when(service.evaluate(eq(broken), any())).thenThrow(foreignKey);

        detector.evaluateAll();

        assertThat(IncidentDetector.isDuplicateOpenIncident(foreignKey)).isFalse();
        verify(service).evaluate(eq(fine), any());
    }

    @Test
    void onlyTheOneOpenIncidentIndexCountsAsTheRace() {
        assertThat(IncidentDetector.isDuplicateOpenIncident(new DataIntegrityViolationException("dup",
                new ConstraintViolationException("insert failed", null, "uq_incidents_one_open_per_monitor"))))
                .isTrue();
        assertThat(IncidentDetector.isDuplicateOpenIncident(new DataIntegrityViolationException("no cause"))).isFalse();
        assertThat(IncidentDetector.isDuplicateOpenIncident(new IllegalStateException("database is down"))).isFalse();
    }

    @Test
    void versionConflictOnAnIncidentIsTheExpectedRace() {
        Monitor changedElsewhere = monitor("Changed elsewhere");
        Monitor fine = monitor("Fine");
        when(monitors.findByEnabledTrueOrderByIdAsc()).thenReturn(List.of(changedElsewhere, fine));
        when(service.evaluate(eq(changedElsewhere), any()))
                .thenThrow(new ObjectOptimisticLockingFailureException(Incident.class.getName(), 5L));

        detector.evaluateAll();

        verify(service).evaluate(eq(fine), any());
    }

    @Test
    void onlyAVersionConflictOnIncidentCountsAsTheRace() {
        assertThat(IncidentDetector.isIncidentChangedElsewhere(
                new ObjectOptimisticLockingFailureException(Incident.class.getName(), 5L))).isTrue();
        assertThat(IncidentDetector.isIncidentChangedElsewhere(
                new ObjectOptimisticLockingFailureException(Monitor.class.getName(), 5L))).isFalse();
        assertThat(IncidentDetector.isIncidentChangedElsewhere(new IllegalStateException("database is down"))).isFalse();
    }

    @Test
    void countsEveryRealChangeAndTimesTheRound() {
        Monitor opened = monitor("Opened");
        Monitor resolved = monitor("Resolved");
        Monitor suppressed = monitor("Suppressed");
        Monitor unchanged = monitor("Unchanged");
        when(monitors.findByEnabledTrueOrderByIdAsc()).thenReturn(List.of(opened, resolved, suppressed, unchanged));
        when(service.evaluate(eq(opened), any())).thenReturn(IncidentService.Change.OPENED);
        when(service.evaluate(eq(resolved), any())).thenReturn(IncidentService.Change.RESOLVED);
        when(service.evaluate(eq(suppressed), any())).thenReturn(IncidentService.Change.SUPPRESSED);

        detector.evaluateAll();
        when(service.evaluate(eq(opened), any())).thenReturn(IncidentService.Change.REOPENED);
        detector.evaluateAll();

        assertThat(changes("opened")).isEqualTo(1);
        assertThat(changes("reopened")).isEqualTo(1);
        assertThat(changes("resolved")).isEqualTo(2);
        assertThat(changes("suppressed")).isEqualTo(2);
        assertThat(meters.find("pulsevigil.incident.changes").counters()).hasSize(4);
        assertThat(meters.get("pulsevigil.incident.evaluation").timer().count()).isEqualTo(2);
    }

    private double changes(String change) {
        return meters.get("pulsevigil.incident.changes").tag("change", change).counter().count();
    }

    private static Monitor monitor(String name) {
        return new Monitor(name, MonitorType.HTTP, "https://example.com", 60, 5000, null, true);
    }
}
