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
        boolean onStatusPage,
        Instant createdAt,
        Instant updatedAt,
        boolean inMaintenance
) {
    public MonitorResponse forGuest() {
        return new MonitorResponse(id, name, type, null, intervalSeconds, timeoutMs, expectedStatus, enabled,
                onStatusPage, createdAt, updatedAt, inMaintenance);
    }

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
                monitor.isOnStatusPage(),
                monitor.getCreatedAt(),
                monitor.getUpdatedAt(),
                inMaintenance);
    }
}
