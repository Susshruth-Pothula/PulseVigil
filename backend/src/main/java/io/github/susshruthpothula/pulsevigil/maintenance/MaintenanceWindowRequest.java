package io.github.susshruthpothula.pulsevigil.maintenance;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

public record MaintenanceWindowRequest(
        @NotBlank @Size(max = 100) String title,
        @NotNull Instant startsAt,
        @NotNull Instant endsAt,
        @NotEmpty @Size(max = MaintenanceWindowService.MAX_MONITORS) List<@NotNull Long> monitorIds
) {
}
