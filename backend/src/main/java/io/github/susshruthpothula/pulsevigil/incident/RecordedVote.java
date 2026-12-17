package io.github.susshruthpothula.pulsevigil.incident;

import io.github.susshruthpothula.pulsevigil.check.CheckErrors;
import io.github.susshruthpothula.pulsevigil.check.CheckResult;
import io.github.susshruthpothula.pulsevigil.check.CheckStatus;
import io.github.susshruthpothula.pulsevigil.quorum.VoteState;
import java.time.Instant;

public record RecordedVote(String region, VoteState state, Instant checkedAt, CheckStatus status, Integer statusCode,
                           Integer responseTimeMs, String error) {

    RecordedVote forGuest() {
        return new RecordedVote(region, state, checkedAt, status, statusCode, responseTimeMs,
                CheckErrors.forGuests(error, statusCode));
    }

    static RecordedVote noData(String region) {
        return new RecordedVote(region, VoteState.NO_DATA, null, null, null, null, null);
    }

    static RecordedVote of(CheckResult result, Instant windowStart) {
        return new RecordedVote(result.getRegion(),
                VoteState.of(result.getStatus(), result.getCheckedAt(), windowStart), result.getCheckedAt(),
                result.getStatus(), result.getStatusCode(), result.getResponseTimeMs(), result.getError());
    }
}
