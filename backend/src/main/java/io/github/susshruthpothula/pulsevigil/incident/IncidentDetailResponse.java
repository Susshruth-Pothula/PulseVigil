package io.github.susshruthpothula.pulsevigil.incident;

import java.util.List;

public record IncidentDetailResponse(
        IncidentResponse incident,
        List<IncidentEventResponse> events,
        long eventsOmitted,
        boolean historyBackfilled,
        int unrecordedReopens
) {
}
