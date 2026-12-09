package io.github.susshruthpothula.pulsevigil.quorum;

import io.github.susshruthpothula.pulsevigil.check.CheckStatus;
import java.time.Instant;

public record RegionResult(String region, CheckStatus status, Instant checkedAt) {
}
