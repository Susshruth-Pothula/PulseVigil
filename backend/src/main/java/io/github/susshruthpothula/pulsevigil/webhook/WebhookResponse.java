package io.github.susshruthpothula.pulsevigil.webhook;

import java.time.Instant;

public record WebhookResponse(
        Long id,
        String name,
        String url,
        boolean enabled,
        Integer reminderMinutes,
        Instant createdAt,
        Instant updatedAt
) {
    static WebhookResponse from(Webhook webhook) {
        return new WebhookResponse(
                webhook.getId(),
                webhook.getName(),
                webhook.getUrl(),
                webhook.isEnabled(),
                webhook.getReminderMinutes(),
                webhook.getCreatedAt(),
                webhook.getUpdatedAt());
    }

    @Override
    public String toString() {
        return "WebhookResponse[id=" + id + ", name=" + name + ", enabled=" + enabled + "]";
    }
}
