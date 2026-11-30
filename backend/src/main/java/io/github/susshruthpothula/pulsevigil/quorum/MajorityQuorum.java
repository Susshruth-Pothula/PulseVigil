package io.github.susshruthpothula.pulsevigil.quorum;

import io.github.susshruthpothula.pulsevigil.check.CheckStatus;
import io.github.susshruthpothula.pulsevigil.quorum.QuorumDecision.Verdict;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Majority vote over the latest result from each region. The rules are written down as tests in
 * {@code MajorityQuorumTest}. Nothing calls this yet, incidents start using it later.
 */
@Component
public class MajorityQuorum implements OutageQuorum {

    @Override
    public QuorumDecision decide(List<RegionResult> results, List<String> regions, Instant now, Duration window) {
        if (regions.isEmpty()) {
            throw new IllegalArgumentException("Need at least one region");
        }
        if (window.isZero() || window.isNegative()) {
            throw new IllegalArgumentException("Window must be positive, was " + window);
        }
        Instant windowStart = now.minus(window);

        // one vote per region: its latest result in the window
        Map<String, RegionResult> latest = new HashMap<>();
        for (RegionResult result : results) {
            if (!regions.contains(result.region()) || !result.checkedAt().isAfter(windowStart)) {
                continue;
            }
            RegionResult previous = latest.get(result.region());
            if (previous == null || result.checkedAt().isAfter(previous.checkedAt())) {
                latest.put(result.region(), result);
            }
        }

        int up = 0;
        int down = 0;
        for (RegionResult vote : latest.values()) {
            if (vote.status() == CheckStatus.UP) {
                up++;
            } else {
                down++;
            }
        }

        int required = regions.size() / 2 + 1;
        Verdict verdict;
        if (down >= required) {
            verdict = Verdict.DOWN;
        } else if (up >= required) {
            verdict = Verdict.UP;
        } else {
            verdict = Verdict.UNKNOWN;
        }
        return new QuorumDecision(verdict, up, down, required);
    }
}
