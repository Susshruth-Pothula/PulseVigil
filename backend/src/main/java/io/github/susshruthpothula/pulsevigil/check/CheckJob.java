package io.github.susshruthpothula.pulsevigil.check;

import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import java.time.Instant;

public record CheckJob(
        long monitorId,
        MonitorType type,
        String target,
        int timeoutMs,
        Integer expectedStatus,
        Instant scheduledAt) {

    public static CheckJob from(Monitor monitor, Instant scheduledAt) {
        return new CheckJob(
                monitor.getId(),
                monitor.getType(),
                monitor.getTarget(),
                monitor.getTimeoutMs(),
                monitor.getExpectedStatus(),
                scheduledAt);
    }
}
