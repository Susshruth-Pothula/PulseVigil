package io.github.susshruthpothula.pulsevigil.quorum;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Majority vote over the latest result from each region. The rules are written down as tests in
 * {@code MajorityQuorumTest}. Nothing calls this yet, incidents start using it later.
 */
@Component
public class MajorityQuorum implements OutageQuorum {

    @Override
    public QuorumDecision decide(List<RegionResult> results, List<String> regions, Instant now, Duration window) {
        // TODO: implement the rules from MajorityQuorumTest, then remove @Disabled there
        throw new UnsupportedOperationException("Quorum logic is not written yet");
    }
}
