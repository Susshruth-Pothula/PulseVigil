package io.github.susshruthpothula.pulsevigil.incident;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class IncidentTest {

    private static final Instant START = Instant.parse("2026-11-30T12:00:00Z");

    @Test
    void newIncidentIsOpen() {
        Incident incident = new Incident(1L, START, 2, 2, "Timed out after 5000 ms");

        assertThat(incident.isOpen()).isTrue();
        assertThat(incident.getResolvedAt()).isNull();
    }

    @Test
    void resolvingClosesIt() {
        Incident incident = new Incident(1L, START, 2, 2, null);

        incident.resolve(START.plusSeconds(300));

        assertThat(incident.isOpen()).isFalse();
        assertThat(incident.getResolvedAt()).isEqualTo(START.plusSeconds(300));
    }

    @Test
    void cantBeResolvedTwice() {
        Incident incident = new Incident(1L, START, 2, 2, null);
        incident.resolve(START.plusSeconds(60));

        assertThatThrownBy(() -> incident.resolve(START.plusSeconds(120)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(incident.getResolvedAt()).isEqualTo(START.plusSeconds(60));
    }

    @Test
    void cantBeResolvedBeforeItStarted() {
        Incident incident = new Incident(1L, START, 2, 2, null);

        assertThatThrownBy(() -> incident.resolve(START.minusSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(incident.isOpen()).isTrue();
    }

    @Test
    void resolvingAtTheSameMomentItStartedIsAllowed() {
        Incident incident = new Incident(1L, START, 2, 2, null);

        incident.resolve(START);

        assertThat(incident.getResolvedAt()).isEqualTo(START);
    }

    @Test
    void longCauseIsCutToFitTheColumn() {
        Incident incident = new Incident(1L, START, 2, 2, "x".repeat(2000));

        assertThat(incident.getCause()).hasSize(Incident.MAX_CAUSE_LENGTH);
    }

    @Test
    void reopenKeepsTheStartAndTakesTheNewOutage() {
        Incident incident = new Incident(1L, START, 2, 2, "Timed out after 5000 ms");
        incident.resolve(START.plusSeconds(240));

        incident.reopen(START.plusSeconds(360), 3, 2, "Connection refused");

        assertThat(incident.isOpen()).isTrue();
        assertThat(incident.getStartedAt()).isEqualTo(START);
        assertThat(incident.getResolvedAt()).isNull();
        assertThat(incident.getLastReopenedAt()).isEqualTo(START.plusSeconds(360));
        assertThat(incident.getReopenCount()).isEqualTo(1);
        assertThat(incident.getDownRegions()).isEqualTo(3);
        assertThat(incident.getCause()).isEqualTo("Connection refused");
    }

    @Test
    void reopeningTwiceCountsBoth() {
        Incident incident = new Incident(1L, START, 2, 2, null);
        incident.resolve(START.plusSeconds(60));
        incident.reopen(START.plusSeconds(120), 2, 2, null);
        incident.resolve(START.plusSeconds(180));
        incident.reopen(START.plusSeconds(240), 2, 2, null);

        assertThat(incident.getReopenCount()).isEqualTo(2);
        assertThat(incident.getLastReopenedAt()).isEqualTo(START.plusSeconds(240));
    }

    @Test
    void openIncidentCantBeReopened() {
        Incident incident = new Incident(1L, START, 2, 2, null);

        assertThatThrownBy(() -> incident.reopen(START.plusSeconds(60), 2, 2, null))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void cantBeReopenedBeforeItWasResolved() {
        Incident incident = new Incident(1L, START, 2, 2, null);
        incident.resolve(START.plusSeconds(60));

        assertThatThrownBy(() -> incident.reopen(START.plusSeconds(30), 2, 2, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(incident.isOpen()).isFalse();
    }

    @Test
    void acknowledgeRecordsWhoAndWhen() {
        Incident incident = new Incident(1L, START, 2, 2, null);

        assertThat(incident.acknowledge("admin", START.plusSeconds(30))).isTrue();

        assertThat(incident.isAcknowledged()).isTrue();
        assertThat(incident.getAcknowledgedBy()).isEqualTo("admin");
        assertThat(incident.getAcknowledgedAt()).isEqualTo(START.plusSeconds(30));
    }

    @Test
    void secondAcknowledgeKeepsTheFirst() {
        Incident incident = new Incident(1L, START, 2, 2, null);
        incident.acknowledge("admin", START.plusSeconds(30));

        assertThat(incident.acknowledge("api-key:pv_abc12345", START.plusSeconds(90))).isFalse();

        assertThat(incident.getAcknowledgedBy()).isEqualTo("admin");
        assertThat(incident.getAcknowledgedAt()).isEqualTo(START.plusSeconds(30));
    }

    @Test
    void resolvedIncidentCantBeAcknowledged() {
        Incident incident = new Incident(1L, START, 2, 2, null);
        incident.resolve(START.plusSeconds(60));

        assertThatThrownBy(() -> incident.acknowledge("admin", START.plusSeconds(90)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(incident.isAcknowledged()).isFalse();
    }

    @Test
    void reopeningKeepsTheAcknowledgement() {
        Incident incident = new Incident(1L, START, 2, 2, null);
        incident.acknowledge("admin", START.plusSeconds(30));
        incident.resolve(START.plusSeconds(60));

        incident.reopen(START.plusSeconds(120), 2, 2, null);

        assertThat(incident.getAcknowledgedBy()).isEqualTo("admin");
    }

    @Test
    void timesAreKeptToMicroseconds() {
        Incident incident = new Incident(1L, Instant.parse("2026-11-30T12:00:00.123456789Z"), 2, 2, null);

        assertThat(incident.getStartedAt()).isEqualTo(Instant.parse("2026-11-30T12:00:00.123456Z"));
    }
}
