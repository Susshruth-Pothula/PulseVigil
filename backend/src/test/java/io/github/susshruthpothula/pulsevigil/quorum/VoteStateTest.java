package io.github.susshruthpothula.pulsevigil.quorum;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.susshruthpothula.pulsevigil.check.CheckStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class VoteStateTest {

    private static final Instant NOW = Instant.parse("2026-12-16T12:00:00Z");
    private static final Duration WINDOW = Duration.ofSeconds(65);
    private static final Instant WINDOW_START = NOW.minus(WINDOW);

    @Test
    void upInsideTheWindowIsUp() {
        assertThat(VoteState.of(CheckStatus.UP, NOW.minusSeconds(10), WINDOW_START)).isEqualTo(VoteState.UP);
    }

    @Test
    void downInsideTheWindowIsDown() {
        assertThat(VoteState.of(CheckStatus.DOWN, NOW.minusSeconds(10), WINDOW_START)).isEqualTo(VoteState.DOWN);
    }

    @Test
    void exactlyAtTheWindowStartIsStale() {
        assertThat(VoteState.of(CheckStatus.DOWN, WINDOW_START, WINDOW_START)).isEqualTo(VoteState.STALE);
    }

    @Test
    void oneMicrosecondAfterTheWindowStartStillCounts() {
        assertThat(VoteState.of(CheckStatus.DOWN, WINDOW_START.plusNanos(1_000), WINDOW_START))
                .isEqualTo(VoteState.DOWN);
    }

    @Test
    void anOlderResultIsStaleWhateverItSaid() {
        assertThat(VoteState.of(CheckStatus.UP, WINDOW_START.minusSeconds(1), WINDOW_START)).isEqualTo(VoteState.STALE);
        assertThat(VoteState.of(CheckStatus.DOWN, WINDOW_START.minusSeconds(1), WINDOW_START))
                .isEqualTo(VoteState.STALE);
    }

    @Test
    void aResultFromTheFutureCounts() {
        assertThat(VoteState.of(CheckStatus.UP, NOW.plusSeconds(5), WINDOW_START)).isEqualTo(VoteState.UP);
    }

    @Test
    void countsExactlyWhenMajorityQuorumCountsIt() {
        MajorityQuorum quorum = new MajorityQuorum();
        List<Instant> times = List.of(NOW.plusSeconds(5), NOW, NOW.minusSeconds(10), WINDOW_START.plusNanos(1_000),
                WINDOW_START, WINDOW_START.minusNanos(1_000), WINDOW_START.minusSeconds(30));
        for (CheckStatus status : CheckStatus.values()) {
            for (Instant checkedAt : times) {
                QuorumDecision decision = quorum.decide(List.of(new RegionResult("eu-test", status, checkedAt)),
                        List.of("eu-test"), NOW, WINDOW);
                VoteState state = VoteState.of(status, checkedAt, WINDOW_START);

                assertThat(decision.upRegions()).as("%s at %s", status, checkedAt)
                        .isEqualTo(state == VoteState.UP ? 1 : 0);
                assertThat(decision.downRegions()).as("%s at %s", status, checkedAt)
                        .isEqualTo(state == VoteState.DOWN ? 1 : 0);
            }
        }
    }
}
