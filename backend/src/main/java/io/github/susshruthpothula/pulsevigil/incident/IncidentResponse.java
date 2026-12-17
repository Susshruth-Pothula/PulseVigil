package io.github.susshruthpothula.pulsevigil.incident;

import io.github.susshruthpothula.pulsevigil.check.CheckErrors;
import java.time.Instant;

public record IncidentResponse(
        long id,
        long monitorId,
        String monitorName,
        boolean open,
        Instant startedAt,
        Instant resolvedAt,
        int downRegions,
        int requiredRegions,
        String cause,
        int reopenCount,
        Instant lastReopenedAt,
        Instant acknowledgedAt,
        String acknowledgedBy
) {
    public IncidentResponse forGuest() {
        return new IncidentResponse(id, monitorId, monitorName, open, startedAt, resolvedAt, downRegions,
                requiredRegions, CheckErrors.forGuests(cause, null), reopenCount, lastReopenedAt, acknowledgedAt,
                null);
    }

    static IncidentResponse from(Incident incident, String monitorName) {
        return new IncidentResponse(
                incident.getId(),
                incident.getMonitorId(),
                monitorName,
                incident.isOpen(),
                incident.getStartedAt(),
                incident.getResolvedAt(),
                incident.getDownRegions(),
                incident.getRequiredRegions(),
                incident.getCause(),
                incident.getReopenCount(),
                incident.getLastReopenedAt(),
                incident.getAcknowledgedAt(),
                incident.getAcknowledgedBy());
    }
}
