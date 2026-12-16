package io.github.susshruthpothula.pulsevigil.quorum;

import io.github.susshruthpothula.pulsevigil.check.CheckStatus;
import java.time.Instant;

public enum VoteState {
    UP,
    DOWN,
    STALE,
    NO_DATA;

    public static VoteState of(CheckStatus status, Instant checkedAt, Instant windowStart) {
        if (!checkedAt.isAfter(windowStart)) {
            return STALE;
        }
        return status == CheckStatus.UP ? UP : DOWN;
    }
}
