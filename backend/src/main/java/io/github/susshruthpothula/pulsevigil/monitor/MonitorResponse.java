package io.github.susshruthpothula.pulsevigil.monitor;

import java.time.Instant;

public record MonitorResponse(
        Long id,
        String name,
        MonitorType type,
        String target,
        int intervalSeconds,
        int timeoutMs,
        Integer expectedStatus,
        boolean enabled,
        Instant createdAt,
        Instant updatedAt,
        // in an active maintenance window right now: checks run, but no incidents open
        boolean inMaintenance
) {
    static MonitorResponse from(Monitor monitor, boolean inMaintenance) {
        return new MonitorResponse(
                monitor.getId(),
                monitor.getName(),
                monitor.getType(),
                monitor.getTarget(),
                monitor.getIntervalSeconds(),
                monitor.getTimeoutMs(),
                monitor.getExpectedStatus(),
                monitor.isEnabled(),
                monitor.getCreatedAt(),
                monitor.getUpdatedAt(),
                inMaintenance);
    }
}
