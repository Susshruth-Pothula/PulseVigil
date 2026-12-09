package io.github.susshruthpothula.pulsevigil.live;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonTypeName;
import io.github.susshruthpothula.pulsevigil.check.CheckStatus;
import java.time.Instant;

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
