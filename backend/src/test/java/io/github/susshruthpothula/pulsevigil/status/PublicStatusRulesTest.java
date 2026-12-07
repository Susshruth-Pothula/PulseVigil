package io.github.susshruthpothula.pulsevigil.status;

import static io.github.susshruthpothula.pulsevigil.status.PublicStatus.State.DOWN;
import static io.github.susshruthpothula.pulsevigil.status.PublicStatus.State.MAINTENANCE;
import static io.github.susshruthpothula.pulsevigil.status.PublicStatus.State.NO_DATA;
import static io.github.susshruthpothula.pulsevigil.status.PublicStatus.State.OPERATIONAL;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.susshruthpothula.pulsevigil.status.PublicStatus.Overall;
import io.github.susshruthpothula.pulsevigil.status.PublicStatus.State;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class PublicStatusRulesTest {

    private static Overall overall(State... states) {
        return PublicStatusBuilder.overall(List.of(states));
    }

    @Nested
    class OneMonitor {

        private static final Instant NOW = Instant.parse("2026-12-07T12:00:00Z");
        private static final Duration WINDOW = Duration.ofSeconds(125);

        @Test
        void anOpenIncidentIsDown() {
            assertThat(PublicStatusBuilder.state(true, false, NOW, WINDOW, NOW)).isEqualTo(DOWN);
        }

        @Test
        void anOpenIncidentWinsOverMaintenance() {
            assertThat(PublicStatusBuilder.state(true, true, NOW, WINDOW, NOW)).isEqualTo(DOWN);
        }

        @Test
        void maintenanceWithoutAnIncident() {
            assertThat(PublicStatusBuilder.state(false, true, null, WINDOW, NOW)).isEqualTo(MAINTENANCE);
        }

        @Test
        void noResultsAtAllIsNoData() {
            assertThat(PublicStatusBuilder.state(false, false, null, WINDOW, NOW)).isEqualTo(NO_DATA);
        }

        @Test
        void aResultOlderThanTheWindowIsNoData() {
            assertThat(PublicStatusBuilder.state(false, false, NOW.minus(WINDOW).minusMillis(1), WINDOW, NOW))
                    .isEqualTo(NO_DATA);
        }

        @Test
        void aResultRightAtTheEdgeOfTheWindowStillCounts() {
            assertThat(PublicStatusBuilder.state(false, false, NOW.minus(WINDOW), WINDOW, NOW))
                    .isEqualTo(OPERATIONAL);
        }

        @Test
        void aRecentResultIsOperational() {
            assertThat(PublicStatusBuilder.state(false, false, NOW.minusSeconds(10), WINDOW, NOW))
                    .isEqualTo(OPERATIONAL);
        }
    }

    @Nested
    class Overall_ {

        @Test
        void noPublicMonitors() {
            assertThat(overall()).isEqualTo(Overall.NONE);
        }

        @Test
        void everythingUp() {
            assertThat(overall(OPERATIONAL, OPERATIONAL)).isEqualTo(Overall.OPERATIONAL);
        }

        @Test
        void theOnlyMonitorDownIsAMajorOutage() {
            assertThat(overall(DOWN)).isEqualTo(Overall.MAJOR_OUTAGE);
        }

        @Test
        void halfDownIsPartial() {
            assertThat(overall(DOWN, OPERATIONAL)).isEqualTo(Overall.PARTIAL_OUTAGE);
        }

        @Test
        void moreThanHalfDownIsMajor() {
            assertThat(overall(DOWN, DOWN, OPERATIONAL)).isEqualTo(Overall.MAJOR_OUTAGE);
        }

        @Test
        void oneOfSeveralDownIsPartial() {
            assertThat(overall(DOWN, OPERATIONAL, OPERATIONAL, OPERATIONAL)).isEqualTo(Overall.PARTIAL_OUTAGE);
        }

        @Test
        void monitorsInMaintenanceDontCountTowardsTheMajority() {
            assertThat(overall(DOWN, OPERATIONAL, MAINTENANCE, MAINTENANCE)).isEqualTo(Overall.PARTIAL_OUTAGE);
            assertThat(overall(DOWN, DOWN, OPERATIONAL, MAINTENANCE)).isEqualTo(Overall.MAJOR_OUTAGE);
        }

        @Test
        void downWhileEverythingElseIsInMaintenanceIsMajor() {
            assertThat(overall(DOWN, MAINTENANCE, MAINTENANCE)).isEqualTo(Overall.MAJOR_OUTAGE);
        }

        @Test
        void anOutageWinsOverNoData() {
            assertThat(overall(DOWN, NO_DATA, OPERATIONAL, OPERATIONAL)).isEqualTo(Overall.PARTIAL_OUTAGE);
        }

        @Test
        void noDataIsNeverShownAsOperational() {
            assertThat(overall(NO_DATA, OPERATIONAL, OPERATIONAL)).isEqualTo(Overall.NO_DATA);
            assertThat(overall(NO_DATA)).isEqualTo(Overall.NO_DATA);
        }

        @Test
        void noDataWinsOverMaintenance() {
            assertThat(overall(NO_DATA, MAINTENANCE)).isEqualTo(Overall.NO_DATA);
        }

        @Test
        void allInMaintenance() {
            assertThat(overall(MAINTENANCE, MAINTENANCE)).isEqualTo(Overall.MAINTENANCE);
        }

        @Test
        void someInMaintenance() {
            assertThat(overall(MAINTENANCE, OPERATIONAL)).isEqualTo(Overall.MAINTENANCE);
        }
    }
}
