package io.github.susshruthpothula.pulsevigil.maintenance;

import java.time.Instant;
import java.util.List;

public record MaintenanceWindowResponse(
        long id,
        String title,
        Instant startsAt,
        Instant endsAt,
        // worked out when the response is made, it isn't stored
        MaintenanceWindow.Status status,
        List<Long> monitorIds,
        String createdBy,
        Instant createdAt,
        Instant updatedAt
) {
    static MaintenanceWindowResponse from(MaintenanceWindow window, Instant now) {
        return new MaintenanceWindowResponse(
                window.getId(),
                window.getTitle(),
                window.getStartsAt(),
                window.getEndsAt(),
                window.statusAt(now),
                window.getMonitorIds(),
                window.getCreatedBy(),
                window.getCreatedAt(),
                window.getUpdatedAt());
    }
}
