package io.github.susshruthpothula.pulsevigil.webhook;

import java.time.Instant;

public record CreatedWebhookResponse(
        Long id,
        String name,
        String url,
        boolean enabled,
        Integer reminderMinutes,
        String secret,
        Instant createdAt,
        Instant updatedAt
) {
    static CreatedWebhookResponse from(Webhook webhook) {
        return new CreatedWebhookResponse(
                webhook.getId(),
                webhook.getName(),
                webhook.getUrl(),
                webhook.isEnabled(),
                webhook.getReminderMinutes(),
                webhook.getSecret(),
                webhook.getCreatedAt(),
                webhook.getUpdatedAt());
    }

    @Override
    public String toString() {
        return "CreatedWebhookResponse[id=" + id + ", name=" + name + ", enabled=" + enabled + "]";
    }
}
