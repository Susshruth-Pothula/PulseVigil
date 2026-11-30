package io.github.susshruthpothula.pulsevigil.quorum;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Decides whether a monitor is really down by looking at what each region saw recently.
 * One region failing on its own is usually a network problem between that agent and the site,
 * so a monitor only counts as down when a majority of the regions agree.
 *
 * <p>It's a plain function of its inputs (no database, no clock), so it's easy to test.
 */
public interface OutageQuorum {

    /**
     * @param results recent results for one monitor, in any order, possibly with several per region
     * @param regions the configured regions (CHECK_REGIONS). Results from other regions don't count.
     * @param now     the time the decision is made for
     * @param window  how far back a result still counts. Only results checked after {@code now - window} count.
     */
    QuorumDecision decide(List<RegionResult> results, List<String> regions, Instant now, Duration window);
}
