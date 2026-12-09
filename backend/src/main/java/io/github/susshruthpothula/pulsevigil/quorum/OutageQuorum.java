package io.github.susshruthpothula.pulsevigil.quorum;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

public interface OutageQuorum {

    QuorumDecision decide(List<RegionResult> results, List<String> regions, Instant now, Duration window);
}
