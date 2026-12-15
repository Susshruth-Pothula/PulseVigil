package io.github.susshruthpothula.pulsevigil.quorum.live;

import static io.github.susshruthpothula.pulsevigil.quorum.QuorumDecision.Verdict.DOWN;
import static io.github.susshruthpothula.pulsevigil.quorum.QuorumDecision.Verdict.UNKNOWN;
import static io.github.susshruthpothula.pulsevigil.quorum.QuorumDecision.Verdict.UP;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.susshruthpothula.pulsevigil.quorum.QuorumDecision.Verdict;
import org.junit.jupiter.api.Test;

class QuorumSituationTest {

    @Test
    void downWithoutAnIncidentIsOnlyPending() {
        assertThat(of(DOWN, false, false, false)).isEqualTo(QuorumSituation.DOWN_INCIDENT_PENDING);
    }

    @Test
    void downInsideTheCooldownWillReopen() {
        assertThat(of(DOWN, false, false, true)).isEqualTo(QuorumSituation.DOWN_REOPEN_PENDING);
    }

    @Test
    void maintenanceWinsOverTheCooldown() {
        assertThat(of(DOWN, false, true, true)).isEqualTo(QuorumSituation.DOWN_SUPPRESSED_BY_MAINTENANCE);
        assertThat(of(DOWN, false, true, false)).isEqualTo(QuorumSituation.DOWN_SUPPRESSED_BY_MAINTENANCE);
    }

    @Test
    void downWithAnOpenIncidentIsTheIncident() {
        assertThat(of(DOWN, true, false, false)).isEqualTo(QuorumSituation.INCIDENT_OPEN);
        assertThat(of(DOWN, true, true, false)).isEqualTo(QuorumSituation.INCIDENT_OPEN);
    }

    @Test
    void upWithAnOpenIncidentIsOnlyPendingResolve() {
        assertThat(of(UP, true, false, false)).isEqualTo(QuorumSituation.UP_RESOLVE_PENDING);
    }

    @Test
    void upWithoutAnIncidentIsUp() {
        assertThat(of(UP, false, false, false)).isEqualTo(QuorumSituation.UP);
        assertThat(of(UP, false, true, true)).isEqualTo(QuorumSituation.UP);
    }

    @Test
    void notEnoughRegionsKeepsAnOpenIncidentOpen() {
        assertThat(of(UNKNOWN, true, false, false)).isEqualTo(QuorumSituation.INCIDENT_OPEN);
        assertThat(of(UNKNOWN, false, false, false)).isEqualTo(QuorumSituation.NOT_ENOUGH_DATA);
    }

    @Test
    void pausedIsPausedWhateverTheRegionsSay() {
        for (Verdict verdict : Verdict.values()) {
            assertThat(QuorumSituation.of(false, verdict, true, true, true)).isEqualTo(QuorumSituation.PAUSED);
            assertThat(QuorumSituation.of(false, verdict, false, false, false)).isEqualTo(QuorumSituation.PAUSED);
        }
    }

    private static QuorumSituation of(Verdict verdict, boolean open, boolean maintenance, boolean canReopen) {
        return QuorumSituation.of(true, verdict, open, maintenance, canReopen);
    }
}
