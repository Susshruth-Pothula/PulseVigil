package io.github.susshruthpothula.pulsevigil.maintenance;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

/**
 * Times are ISO-8601 with an offset, e.g. {@code 2026-12-04T22:00:00Z} or {@code 2026-12-04T23:00:00+01:00}.
 * The rules that depend on the current time or on other rows are checked in {@link MaintenanceWindowService}.
 */
public record MaintenanceWindowRequest(
        @NotBlank @Size(max = 100) String title,
        @NotNull Instant startsAt,
        @NotNull Instant endsAt,
        @NotEmpty @Size(max = MaintenanceWindowService.MAX_MONITORS) List<@NotNull Long> monitorIds
) {
}
