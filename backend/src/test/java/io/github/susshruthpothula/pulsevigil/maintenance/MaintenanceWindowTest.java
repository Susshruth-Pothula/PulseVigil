package io.github.susshruthpothula.pulsevigil.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindow.Status;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class MaintenanceWindowTest {

    private static final Instant START = Instant.parse("2026-12-04T22:00:00Z");
    private static final Instant END = Instant.parse("2026-12-04T23:30:00Z");

    private final MaintenanceWindow window = new MaintenanceWindow("Database upgrade", START, END, List.of(3L, 1L),
            "admin");

    @Test
    void activeFromItsStartUpToButNotIncludingItsEnd() {
        assertThat(window.statusAt(START.minusNanos(1000))).isEqualTo(Status.UPCOMING);
        assertThat(window.statusAt(START)).isEqualTo(Status.ACTIVE);
        assertThat(window.statusAt(END.minusNanos(1000))).isEqualTo(Status.ACTIVE);
        assertThat(window.statusAt(END)).isEqualTo(Status.ENDED);
        assertThat(window.isActiveAt(START)).isTrue();
        assertThat(window.isActiveAt(END)).isFalse();
    }

    @Test
    void endingAnActiveWindowEndsItNow() {
        Instant now = START.plusSeconds(600);

        assertThat(window.end(now)).isTrue();

        assertThat(window.getEndsAt()).isEqualTo(now);
        assertThat(window.statusAt(now)).isEqualTo(Status.ENDED);
        assertThat(window.getStartsAt()).isEqualTo(START);
    }

    @Test
    void endingAgainChangesNothing() {
        Instant firstEnd = START.plusSeconds(600);
        window.end(firstEnd);

        assertThat(window.end(firstEnd.plusSeconds(60))).isFalse();
        assertThat(window.getEndsAt()).isEqualTo(firstEnd);
    }

    @Test
    void endingAWindowThatEndedByItselfChangesNothing() {
        assertThat(window.end(END.plusSeconds(60))).isFalse();
        assertThat(window.getEndsAt()).isEqualTo(END);
    }

    @Test
    void aWindowThatHasntStartedCantBeEnded() {
        assertThatThrownBy(() -> window.end(START.minusSeconds(1))).isInstanceOf(IllegalStateException.class);
        assertThat(window.getEndsAt()).isEqualTo(END);
    }

    // active at exactly its start, so it can be ended right then and covers no time at all
    @Test
    void endingAtTheMomentItStartsLeavesAnEmptyWindow() {
        assertThat(window.end(START)).isTrue();
        assertThat(window.getEndsAt()).isEqualTo(START);
        assertThat(window.statusAt(START)).isEqualTo(Status.ENDED);
    }

    @Test
    void updateReplacesTheMonitors() {
        window.update("Longer upgrade", START, END.plusSeconds(1800), List.of(1L, 7L));

        assertThat(window.getTitle()).isEqualTo("Longer upgrade");
        assertThat(window.getEndsAt()).isEqualTo(END.plusSeconds(1800));
        assertThat(window.getMonitorIds()).containsExactly(1L, 7L);
        assertThat(window.getCreatedBy()).isEqualTo("admin");
    }

    @Test
    void timesAreKeptToTheMicrosecondLikePostgres() {
        MaintenanceWindow precise = new MaintenanceWindow("x", START.plusNanos(1_234_567), END, List.of(1L), "admin");

        assertThat(precise.getStartsAt()).isEqualTo(START.plusNanos(1_234_000));
    }
}
