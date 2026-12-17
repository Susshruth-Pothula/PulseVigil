package io.github.susshruthpothula.pulsevigil.check;

import java.time.Instant;
import java.util.List;

public record ResultRangeResponse(Instant from, Instant to, List<CheckResultResponse> results, String nextCursor) {

    public ResultRangeResponse forGuest() {
        return new ResultRangeResponse(from, to, results.stream().map(CheckResultResponse::forGuest).toList(),
                nextCursor);
    }
}
