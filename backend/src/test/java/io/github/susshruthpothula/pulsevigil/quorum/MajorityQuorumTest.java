package io.github.susshruthpothula.pulsevigil.quorum;

import static io.github.susshruthpothula.pulsevigil.check.CheckStatus.DOWN;
import static io.github.susshruthpothula.pulsevigil.check.CheckStatus.UP;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.susshruthpothula.pulsevigil.check.CheckStatus;
import io.github.susshruthpothula.pulsevigil.quorum.QuorumDecision.Verdict;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * The rules for confirming an outage. A region's vote is its latest result inside the window,
 * and a verdict needs a majority of the configured regions (2 of 3).
 */
@Disabled("The quorum logic comes in the next commit")
class MajorityQuorumTest {

    private static final List<String> REGIONS = List.of("eu-central", "us-east", "ap-south");
    private static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");
    private static final Duration WINDOW = Duration.ofMinutes(2);

    private final OutageQuorum quorum = new MajorityQuorum();

    @Nested
    class Voting {

        @Test
        void allRegionsUpIsUp() {
            QuorumDecision decision = decide(
                    result("eu-central", UP, 10), result("us-east", UP, 12), result("ap-south", UP, 15));

            assertThat(decision).isEqualTo(new QuorumDecision(Verdict.UP, 3, 0, 2));
        }

        @Test
        void twoOfThreeDownIsAConfirmedOutage() {
            QuorumDecision decision = decide(
                    result("eu-central", DOWN, 10), result("us-east", DOWN, 12), result("ap-south", UP, 15));

            assertThat(decision).isEqualTo(new QuorumDecision(Verdict.DOWN, 1, 2, 2));
        }

        @Test
        void allRegionsDownIsDown() {
            QuorumDecision decision = decide(
                    result("eu-central", DOWN, 10), result("us-east", DOWN, 12), result("ap-south", DOWN, 15));

            assertThat(decision).isEqualTo(new QuorumDecision(Verdict.DOWN, 0, 3, 2));
        }

        // the whole point: one bad network path doesn't open an incident
        @Test
        void oneRegionDownOnItsOwnIsStillUp() {
            QuorumDecision decision = decide(
                    result("eu-central", UP, 10), result("us-east", DOWN, 12), result("ap-south", UP, 15));

            assertThat(decision).isEqualTo(new QuorumDecision(Verdict.UP, 2, 1, 2));
        }

        @Test
        void splitWithARegionMissingIsUnknown() {
            QuorumDecision decision = decide(result("eu-central", UP, 10), result("us-east", DOWN, 12));

            assertThat(decision).isEqualTo(new QuorumDecision(Verdict.UNKNOWN, 1, 1, 2));
        }

        @Test
        void oneRegionReportingIsNotEnoughToSayDown() {
            QuorumDecision decision = decide(result("us-east", DOWN, 12));

            assertThat(decision).isEqualTo(new QuorumDecision(Verdict.UNKNOWN, 0, 1, 2));
        }

        @Test
        void twoRegionsUpIsEnoughEvenIfTheThirdIsSilent() {
            QuorumDecision decision = decide(result("eu-central", UP, 10), result("ap-south", UP, 15));

            assertThat(decision).isEqualTo(new QuorumDecision(Verdict.UP, 2, 0, 2));
        }

        @Test
        void noResultsIsUnknown() {
            assertThat(decide()).isEqualTo(new QuorumDecision(Verdict.UNKNOWN, 0, 0, 2));
        }
    }

    @Nested
    class OneVotePerRegion {

        @Test
        void onlyTheLatestResultOfARegionCounts() {
            // us-east was down, then came back
            QuorumDecision decision = decide(
                    result("us-east", DOWN, 90), result("us-east", UP, 30),
                    result("eu-central", DOWN, 20), result("ap-south", UP, 15));

            assertThat(decision).isEqualTo(new QuorumDecision(Verdict.UP, 2, 1, 2));
        }

        @Test
        void orderOfTheInputDoesNotMatter() {
            QuorumDecision decision = decide(
                    result("us-east", UP, 30), result("us-east", DOWN, 90),
                    result("eu-central", DOWN, 20), result("ap-south", UP, 15));

            assertThat(decision.verdict()).isEqualTo(Verdict.UP);
            assertThat(decision.downRegions()).isEqualTo(1);
        }

        // the scheduler can queue a check twice, so one region can send several results
        @Test
        void manyFailuresFromOneRegionAreStillOneVote() {
            QuorumDecision decision = decide(
                    result("us-east", DOWN, 10), result("us-east", DOWN, 11), result("us-east", DOWN, 12));

            assertThat(decision).isEqualTo(new QuorumDecision(Verdict.UNKNOWN, 0, 1, 2));
        }
    }

    @Nested
    class Window {

        @Test
        void resultsOlderThanTheWindowDontCount() {
            QuorumDecision decision = decide(
                    result("eu-central", DOWN, 200), result("us-east", DOWN, 180), result("ap-south", UP, 15));

            assertThat(decision).isEqualTo(new QuorumDecision(Verdict.UNKNOWN, 1, 0, 2));
        }

        @Test
        void oldFailureIsReplacedByNothingNotByItself() {
            // us-east's last result is old, so us-east just has no vote
            QuorumDecision decision = decide(
                    result("us-east", DOWN, 300), result("eu-central", UP, 10), result("ap-south", UP, 15));

            assertThat(decision).isEqualTo(new QuorumDecision(Verdict.UP, 2, 0, 2));
        }

        @Test
        void resultExactlyAtTheStartOfTheWindowDoesntCount() {
            QuorumDecision decision = decide(
                    result("eu-central", DOWN, 120), result("us-east", DOWN, 119));

            assertThat(decision).isEqualTo(new QuorumDecision(Verdict.UNKNOWN, 0, 1, 2));
        }

        // an agent's clock can be a little ahead of the backend's
        @Test
        void resultSlightlyInTheFutureCounts() {
            QuorumDecision decision = decide(
                    new RegionResult("eu-central", DOWN, NOW.plusSeconds(2)), result("us-east", DOWN, 5));

            assertThat(decision.verdict()).isEqualTo(Verdict.DOWN);
        }
    }

    @Nested
    class Regions {

        // e.g. old results saved as "local" before the agents existed
        @Test
        void resultsFromRegionsThatArentConfiguredAreIgnored() {
            QuorumDecision decision = decide(
                    result("local", DOWN, 5), result("eu-west", DOWN, 6), result("us-east", DOWN, 12));

            assertThat(decision).isEqualTo(new QuorumDecision(Verdict.UNKNOWN, 0, 1, 2));
        }

        @Test
        void singleRegionDecidesOnItsOwn() {
            QuorumDecision decision = quorum.decide(
                    List.of(result("local", DOWN, 5)), List.of("local"), NOW, WINDOW);

            assertThat(decision).isEqualTo(new QuorumDecision(Verdict.DOWN, 0, 1, 1));
        }

        @Test
        void majorityIsMoreThanHalf() {
            assertThat(required(1)).isEqualTo(1);
            assertThat(required(2)).isEqualTo(2);
            assertThat(required(3)).isEqualTo(2);
            assertThat(required(4)).isEqualTo(3);
            assertThat(required(5)).isEqualTo(3);
        }

        @Test
        void twoOfFourDownIsNotAMajority() {
            List<String> four = List.of("eu-central", "us-east", "ap-south", "sa-east");
            QuorumDecision decision = quorum.decide(List.of(
                    result("eu-central", DOWN, 10), result("us-east", DOWN, 11),
                    result("ap-south", UP, 12), result("sa-east", UP, 13)), four, NOW, WINDOW);

            assertThat(decision).isEqualTo(new QuorumDecision(Verdict.UNKNOWN, 2, 2, 3));
        }

        private int required(int regionCount) {
            List<String> regions = List.of("r1", "r2", "r3", "r4", "r5").subList(0, regionCount);
            return quorum.decide(List.of(), regions, NOW, WINDOW).requiredRegions();
        }
    }

    @Nested
    class BadInput {

        @Test
        void noConfiguredRegionsIsRejected() {
            assertThatThrownBy(() -> quorum.decide(List.of(), List.of(), NOW, WINDOW))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void windowMustBePositive() {
            assertThatThrownBy(() -> quorum.decide(List.of(), REGIONS, NOW, Duration.ZERO))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    private QuorumDecision decide(RegionResult... results) {
        return quorum.decide(List.of(results), REGIONS, NOW, WINDOW);
    }

    private static RegionResult result(String region, CheckStatus status, int secondsAgo) {
        return new RegionResult(region, status, NOW.minusSeconds(secondsAgo));
    }
}
