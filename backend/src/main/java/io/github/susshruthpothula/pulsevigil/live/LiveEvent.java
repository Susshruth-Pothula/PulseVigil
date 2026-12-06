package io.github.susshruthpothula.pulsevigil.live;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonTypeName;
import io.github.susshruthpothula.pulsevigil.check.CheckStatus;
import java.time.Instant;

/**
 * Something changed that an open dashboard might want to show. Events only say what changed,
 * the dashboard fetches the details from the API. They aren't stored, so a dashboard that was
 * disconnected for a while should reload instead of waiting for the events it missed.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(LiveEvent.CheckResult.class),
        @JsonSubTypes.Type(LiveEvent.IncidentChanged.class),
        @JsonSubTypes.Type(LiveEvent.MonitorChanged.class)
})
public sealed interface LiveEvent {

    @JsonTypeName("check.result")
    record CheckResult(long monitorId, String region, CheckStatus status, int responseTimeMs, Instant checkedAt)
            implements LiveEvent {
    }

    @JsonTypeName("incident.changed")
    record IncidentChanged(long incidentId, long monitorId, IncidentChange change) implements LiveEvent {
    }

    @JsonTypeName("monitor.changed")
    record MonitorChanged(long monitorId, MonitorChange change) implements LiveEvent {
    }

    enum IncidentChange { OPENED, REOPENED, RESOLVED, ACKNOWLEDGED }

    enum MonitorChange { CREATED, UPDATED, DELETED }
}
