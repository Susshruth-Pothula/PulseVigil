package io.github.susshruthpothula.pulsevigil.webhook;

import io.github.susshruthpothula.pulsevigil.incident.Incident;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import java.time.Instant;

/** The JSON body of a webhook request. Built when the delivery is created and stored as it is. */
record WebhookPayload(String event, Instant occurredAt, IncidentInfo incident) {

    record IncidentInfo(
            Long id,
            Long monitorId,
            String monitorName,
            boolean open,
            Instant startedAt,
            Instant resolvedAt,
            int downRegions,
            int requiredRegions,
            String cause,
            int reopenCount,
            Instant acknowledgedAt,
            String acknowledgedBy
    ) {
    }

    static WebhookPayload of(WebhookEvent event, Incident incident, Monitor monitor, Instant occurredAt) {
        return new WebhookPayload(event.value(), occurredAt, new IncidentInfo(
                incident.getId(),
                incident.getMonitorId(),
                monitor != null ? monitor.getName() : null,
                incident.isOpen(),
                incident.getStartedAt(),
                incident.getResolvedAt(),
                incident.getDownRegions(),
                incident.getRequiredRegions(),
                incident.getCause(),
                incident.getReopenCount(),
                incident.getAcknowledgedAt(),
                incident.getAcknowledgedBy()));
    }
}
