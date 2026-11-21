package io.github.susshruthpothula.pulsevigil.check;

import java.time.Instant;

public record CheckResultResponse(
        Instant checkedAt,
        CheckStatus status,
        int responseTimeMs,
        Integer statusCode,
        String error
) {
    static CheckResultResponse from(CheckResult result) {
        return new CheckResultResponse(
                result.getCheckedAt(),
                result.getStatus(),
                result.getResponseTimeMs(),
                result.getStatusCode(),
                result.getError());
    }
}
