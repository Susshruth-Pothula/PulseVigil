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
    void timesAreKeptToMicroseconds() {
        Incident incident = new Incident(1L, Instant.parse("2026-11-30T12:00:00.123456789Z"), 2, 2, null);

        assertThat(incident.getStartedAt()).isEqualTo(Instant.parse("2026-11-30T12:00:00.123456Z"));
    }
}
