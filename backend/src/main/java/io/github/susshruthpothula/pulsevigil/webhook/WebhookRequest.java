package io.github.susshruthpothula.pulsevigil.webhook;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record WebhookRequest(
        @NotBlank @Size(max = 100) String name,
        @NotBlank @Size(max = 2048) @WebhookUrl String url,
        Boolean enabled,
        // null = no reminders
        @Min(5) @Max(1440) Integer reminderMinutes
) {
    boolean enabledOrDefault() {
        return enabled == null || enabled;
    }
}
