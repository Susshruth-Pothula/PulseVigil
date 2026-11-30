package io.github.susshruthpothula.pulsevigil.incident;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

// Not @Transactional on purpose: every repository call gets its own persistence context,
// so loading the same incident twice gives two separate copies, like two instances would have.
@SpringBootTest
class IncidentRepositoryTest {

    private static final Instant START = Instant.parse("2026-11-30T12:00:00Z");

    @Autowired
    private IncidentRepository incidents;

    @Autowired
    private MonitorRepository monitors;

    @Autowired
    private JdbcTemplate jdbc;

    private Monitor monitor;

    @BeforeEach
    void setUp() {
        monitor = monitors.save(new Monitor("Example", MonitorType.HTTP, "https://example.com", 60, 5000, null, true));
    }

    @AfterEach
    void tearDown() {
        // incidents go with the monitor through ON DELETE CASCADE
        if (monitors.existsById(monitor.getId())) {
            monitors.deleteById(monitor.getId());
        }
    }

    @Test
    void savedIncidentComesBackTheSame() {
        Incident saved = incidents.save(new Incident(monitor.getId(), START, 3, 2, "Timed out after 5000 ms"));

        Incident loaded = incidents.findById(saved.getId()).orElseThrow();

        assertThat(loaded.getMonitorId()).isEqualTo(monitor.getId());
        assertThat(loaded.getStartedAt()).isEqualTo(START);
        assertThat(loaded.isOpen()).isTrue();
        assertThat(loaded.getDownRegions()).isEqualTo(3);
        assertThat(loaded.getRequiredRegions()).isEqualTo(2);
        assertThat(loaded.getCause()).isEqualTo("Timed out after 5000 ms");
    }

    @Test
    void findsTheOpenIncidentOnly() {
        Incident old = new Incident(monitor.getId(), START, 2, 2, null);
        old.resolve(START.plusSeconds(60));
        incidents.save(old);
        Incident open = incidents.save(new Incident(monitor.getId(), START.plusSeconds(600), 2, 2, null));

        assertThat(incidents.findByMonitorIdAndResolvedAtIsNull(monitor.getId()))
                .get().extracting(Incident::getId).isEqualTo(open.getId());
    }

    @Test
    void noOpenIncidentIsEmpty() {
        assertThat(incidents.findByMonitorIdAndResolvedAtIsNull(monitor.getId())).isEmpty();
    }

    // the database is the last line of defence when two instances try to open one at the same time
    @Test
    void secondOpenIncidentForTheSameMonitorIsRejected() {
        incidents.saveAndFlush(new Incident(monitor.getId(), START, 2, 2, null));

        assertThatThrownBy(() -> incidents.saveAndFlush(new Incident(monitor.getId(), START.plusSeconds(5), 2, 2, null)))
                .isInstanceOf(DataIntegrityViolationException.class)
                // the detector skips exactly this error quietly
                .matches(IncidentDetector::isDuplicateOpenIncident, "is the one-open-incident clash");
    }

    @Test
    void newIncidentCanOpenAfterTheLastOneWasResolved() {
        Incident first = incidents.saveAndFlush(new Incident(monitor.getId(), START, 2, 2, null));
        first.resolve(START.plusSeconds(60));
        incidents.saveAndFlush(first);

        incidents.saveAndFlush(new Incident(monitor.getId(), START.plusSeconds(120), 2, 2, null));

        assertThat(incidents.findByMonitorIdOrderByStartedAtDescIdDesc(monitor.getId(), PageRequest.of(0, 10))).hasSize(2);
    }

    @Test
    void otherMonitorsCanHaveTheirOwnOpenIncident() {
        Monitor other = monitors.save(new Monitor("Other", MonitorType.TCP, "example.com:443", 60, 5000, null, true));
        try {
            incidents.saveAndFlush(new Incident(monitor.getId(), START, 2, 2, null));
            incidents.saveAndFlush(new Incident(other.getId(), START, 2, 2, null));

            assertThat(incidents.findByMonitorIdAndResolvedAtIsNull(other.getId())).isPresent();
        } finally {
            monitors.deleteById(other.getId());
        }
    }

    @Test
    void fewerDownRegionsThanRequiredIsRejected() {
        assertThatThrownBy(() -> incidents.saveAndFlush(new Incident(monitor.getId(), START, 1, 2, null)))
                .isInstanceOf(DataIntegrityViolationException.class)
                // a broken check constraint is a bug, not the expected race
                .matches(e -> !IncidentDetector.isDuplicateOpenIncident(e), "is not the one-open-incident clash");
    }

    @Test
    void incidentForAMonitorThatNoLongerExistsIsRejected() {
        Long gone = monitor.getId();
        monitors.deleteById(gone);

        assertThatThrownBy(() -> incidents.saveAndFlush(new Incident(gone, START, 2, 2, null)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .matches(e -> !IncidentDetector.isDuplicateOpenIncident(e), "is not the one-open-incident clash");
    }

    @Test
    void historyIsNewestFirstAndLimited() {
        for (int i = 0; i < 3; i++) {
            Incident incident = new Incident(monitor.getId(), START.plusSeconds(i * 600L), 2, 2, null);
            incident.resolve(START.plusSeconds(i * 600L + 60));
            incidents.save(incident);
        }

        assertThat(incidents.findByMonitorIdOrderByStartedAtDescIdDesc(monitor.getId(), PageRequest.of(0, 2)))
                .extracting(Incident::getStartedAt)
                .containsExactly(START.plusSeconds(1200), START.plusSeconds(600));
    }

    @Test
    void deletingTheMonitorDeletesItsIncidents() {
        Incident saved = incidents.save(new Incident(monitor.getId(), START, 2, 2, null));

        monitors.deleteById(monitor.getId());

        assertThat(incidents.findById(saved.getId())).isEmpty();
    }

    // --- ordering

    @Test
    void sameStartTimeIsOrderedByIdNewestFirst() {
        Incident first = resolvedIncident(START, 60);
        Incident second = resolvedIncident(START, 120);

        assertThat(incidents.findByMonitorIdOrderByStartedAtDescIdDesc(monitor.getId(), PageRequest.of(0, 10)))
                .extracting(Incident::getId).containsExactly(second.getId(), first.getId());
        assertThat(incidents.findFirstByMonitorIdOrderByStartedAtDescIdDesc(monitor.getId()))
                .get().extracting(Incident::getId).isEqualTo(second.getId());
    }

    @Test
    void latestIncidentIsTheNewestByStartTime() {
        Incident older = resolvedIncident(START, 60);
        Incident newer = resolvedIncident(START.plusSeconds(600), 60);

        assertThat(incidents.findFirstByMonitorIdOrderByStartedAtDescIdDesc(monitor.getId()))
                .get().extracting(Incident::getId).isEqualTo(newer.getId()).isNotEqualTo(older.getId());
    }

    // --- new constraints (written with plain SQL, since the entity never produces these states)

    @Test
    void acknowledgedAtWithoutWhoIsRejected() {
        Incident incident = incidents.save(new Incident(monitor.getId(), START, 2, 2, null));

        assertThatThrownBy(() -> jdbc.update("UPDATE incidents SET acknowledged_at = now() WHERE id = ?", incident.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void reopenedBeforeItStartedIsRejected() {
        Incident incident = incidents.save(new Incident(monitor.getId(), START, 2, 2, null));

        assertThatThrownBy(() -> jdbc.update("UPDATE incidents SET last_reopened_at = ? WHERE id = ?",
                java.sql.Timestamp.from(START.minusSeconds(1)), incident.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // --- optimistic locking: two copies of the same row, changed one after the other

    @Test
    void secondReopenFromAStaleCopyFailsAndLosesNothing() {
        Incident resolved = resolvedIncident(START, 240);
        Incident copyA = incidents.findById(resolved.getId()).orElseThrow();
        Incident copyB = incidents.findById(resolved.getId()).orElseThrow();
        assertThat(copyA).isNotSameAs(copyB);

        copyA.reopen(START.plusSeconds(300), 3, 2, "seen by A");
        incidents.saveAndFlush(copyA);
        copyB.reopen(START.plusSeconds(301), 2, 2, "seen by B");

        assertThatThrownBy(() -> incidents.saveAndFlush(copyB))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class)
                // the detector skips exactly this conflict quietly
                .matches(IncidentDetector::isIncidentChangedElsewhere, "is a version conflict on Incident");

        Incident stored = incidents.findById(resolved.getId()).orElseThrow();
        assertThat(stored.getReopenCount()).isEqualTo(1);
        assertThat(stored.getLastReopenedAt()).isEqualTo(START.plusSeconds(300));
        assertThat(stored.getCause()).isEqualTo("seen by A");
        assertThat(stored.getDownRegions()).isEqualTo(3);
    }

    @Test
    void acknowledgeFromAStaleCopyCantUndoAResolve() {
        Incident open = incidents.save(new Incident(monitor.getId(), START, 2, 2, null));
        Incident detectorCopy = incidents.findById(open.getId()).orElseThrow();
        Incident adminCopy = incidents.findById(open.getId()).orElseThrow();

        detectorCopy.resolve(START.plusSeconds(120));
        incidents.saveAndFlush(detectorCopy);
        // the admin's copy still looks open, so acknowledging it works in memory
        adminCopy.acknowledge("admin", START.plusSeconds(121));

        assertThatThrownBy(() -> incidents.saveAndFlush(adminCopy))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        Incident stored = incidents.findById(open.getId()).orElseThrow();
        assertThat(stored.getResolvedAt()).isEqualTo(START.plusSeconds(120));
        assertThat(stored.isAcknowledged()).isFalse();
    }

    @Test
    void everySaveBumpsTheVersion() {
        Incident incident = incidents.save(new Incident(monitor.getId(), START, 2, 2, null));
        long before = incident.getVersion();

        incident.acknowledge("admin", START.plusSeconds(10));
        Incident saved = incidents.saveAndFlush(incident);

        assertThat(saved.getVersion()).isEqualTo(before + 1);
    }

    private Incident resolvedIncident(Instant start, int resolvedAfterSeconds) {
        Incident incident = new Incident(monitor.getId(), start, 2, 2, null);
        incident.resolve(start.plusSeconds(resolvedAfterSeconds));
        return incidents.saveAndFlush(incident);
    }
}
