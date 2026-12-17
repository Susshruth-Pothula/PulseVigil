package io.github.susshruthpothula.pulsevigil.incident;

import java.time.Instant;
import java.util.List;

public record IncidentEventResponse(
        long id,
        IncidentEventKind kind,
        Instant at,
        Integer upRegions,
        Integer downRegions,
        Integer requiredRegions,
        Long windowMs,
        List<RecordedVote> votes,
        String actor,
        boolean backfilled
) {

    IncidentEventResponse forGuest() {
        return new IncidentEventResponse(id, kind, at, upRegions, downRegions, requiredRegions, windowMs,
                votes == null ? null : votes.stream().map(RecordedVote::forGuest).toList(), null, backfilled);
    }
}
