package io.github.susshruthpothula.pulsevigil.incident;

import java.util.List;

public record IncidentDetailResponse(
        IncidentResponse incident,
        List<IncidentEventResponse> events,
        long eventsOmitted,
        boolean historyBackfilled,
        int unrecordedReopens
) {

    public IncidentDetailResponse forGuest() {
        return new IncidentDetailResponse(incident.forGuest(),
                events.stream().map(IncidentEventResponse::forGuest).toList(), eventsOmitted, historyBackfilled,
                unrecordedReopens);
    }
}
