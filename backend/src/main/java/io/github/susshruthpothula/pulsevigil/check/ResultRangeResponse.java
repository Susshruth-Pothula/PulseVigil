package io.github.susshruthpothula.pulsevigil.check;

import java.time.Instant;
import java.util.List;

public record ResultRangeResponse(Instant from, Instant to, List<CheckResultResponse> results, String nextCursor) {
}
