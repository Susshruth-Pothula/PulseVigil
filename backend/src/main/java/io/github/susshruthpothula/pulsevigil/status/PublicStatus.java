package io.github.susshruthpothula.pulsevigil.status;

import io.github.susshruthpothula.pulsevigil.uptime.UptimeResponses.DayUptime;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record PublicStatus(
        String title,
        Overall overall,
        Instant updatedAt,
        List<Service> monitors,
        List<Maintenance> maintenance,
        List<PastIncident> incidents
) {

    public enum Overall { NONE, MAJOR_OUTAGE, PARTIAL_OUTAGE, NO_DATA, MAINTENANCE, OPERATIONAL }

    public enum State { DOWN, MAINTENANCE, NO_DATA, OPERATIONAL }

    public record Service(String name, State status, BigDecimal uptime90d, List<DayUptime> days) {
    }

    public record Maintenance(String title, Instant startsAt, Instant endsAt, List<String> monitors) {
    }

    public record PastIncident(String monitor, Instant startedAt, Instant resolvedAt) {
    }
}
