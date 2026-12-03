package io.github.susshruthpothula.pulsevigil.webhook;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Entity
@Table(name = "webhook_deliveries")
public class WebhookDelivery {

    public enum Status { PENDING, SENDING, SENT, FAILED }

    static final int MAX_ERROR_LENGTH = 500;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "webhook_id", nullable = false, updatable = false)
    private Long webhookId;

    @Column(name = "incident_id", nullable = false, updatable = false)
    private Long incidentId;

    @Column(nullable = false, length = 30, updatable = false)
    private String event;

    @Column(nullable = false, updatable = false, columnDefinition = "text")
    private String payload;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Status status;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "response_status")
    private Integer responseStatus;

    @Column(length = MAX_ERROR_LENGTH)
    private String error;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "last_attempt_at")
    private Instant lastAttemptAt;

    // only set while PENDING: when it may be sent (again)
    @Column(name = "next_attempt_at")
    private Instant nextAttemptAt;

    protected WebhookDelivery() {
    }

    public WebhookDelivery(Long webhookId, Long incidentId, WebhookEvent event, String payload, Instant createdAt) {
        this.webhookId = webhookId;
        this.incidentId = incidentId;
        this.event = event.value();
        this.payload = payload;
        this.status = Status.PENDING;
        this.createdAt = createdAt.truncatedTo(ChronoUnit.MICROS);
        this.nextAttemptAt = this.createdAt;
    }

    void markSent(int responseStatus) {
        this.status = Status.SENT;
        this.responseStatus = responseStatus;
        this.error = null;
        this.nextAttemptAt = null;
    }

    /** Final: no more attempts. */
    void markFailed(Integer responseStatus, String error) {
        this.status = Status.FAILED;
        this.responseStatus = responseStatus;
        this.error = cut(error);
        this.nextAttemptAt = null;
    }

    /** This attempt failed, try again at {@code at}. Keeps the failure so it shows what's going on meanwhile. */
    void retryAt(Instant at, Integer responseStatus, String error) {
        this.status = Status.PENDING;
        this.responseStatus = responseStatus;
        this.error = cut(error);
        this.nextAttemptAt = at.truncatedTo(ChronoUnit.MICROS);
    }

    private static String cut(String error) {
        return error == null || error.length() <= MAX_ERROR_LENGTH ? error : error.substring(0, MAX_ERROR_LENGTH);
    }

    public Long getId() { return id; }
    public Long getWebhookId() { return webhookId; }
    public Long getIncidentId() { return incidentId; }
    public String getEvent() { return event; }
    public String getPayload() { return payload; }
    public Status getStatus() { return status; }
    public int getAttempts() { return attempts; }
    public Integer getResponseStatus() { return responseStatus; }
    public String getError() { return error; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getLastAttemptAt() { return lastAttemptAt; }
    public Instant getNextAttemptAt() { return nextAttemptAt; }
}
