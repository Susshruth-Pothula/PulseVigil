package io.github.susshruthpothula.pulsevigil.webhook;

public enum WebhookEvent {
    OPENED("incident.opened"),
    REOPENED("incident.reopened"),
    RESOLVED("incident.resolved"),
    REMINDER("incident.reminder");

    private final String value;

    WebhookEvent(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }
}
