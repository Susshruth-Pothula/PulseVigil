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

    /** The name receivers see, in the body and the X-PulseVigil-Event header. */
    public String value() {
        return value;
    }
}
