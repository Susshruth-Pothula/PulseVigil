package io.github.susshruthpothula.pulsevigil.check;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class NextCheckAtTest {

    private static final Instant NOW = Instant.parse("2026-11-19T12:00:00Z");

    @Test
    void onTimeMonitorKeepsItsInterval() {
        Instant previous = NOW.minusSeconds(5);

        assertThat(CheckSchedulingService.nextCheckAt(previous, 60, NOW)).isEqualTo(previous.plusSeconds(60));
    }

    @Test
    void lateMonitorStartsAgainFromNow() {
        Instant previous = NOW.minusSeconds(3600);

        assertThat(CheckSchedulingService.nextCheckAt(previous, 60, NOW)).isEqualTo(NOW.plusSeconds(60));
    }

    @Test
    void nextCheckIsNeverNow() {
        Instant previous = NOW.minusSeconds(60);

        assertThat(CheckSchedulingService.nextCheckAt(previous, 60, NOW)).isEqualTo(NOW.plusSeconds(60));
    }
}
