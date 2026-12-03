-- One row per alert per webhook. Rows are added in the same transaction as the incident change,
-- and a background job sends them.
CREATE TABLE webhook_deliveries (
    id              BIGSERIAL PRIMARY KEY,
    webhook_id      BIGINT       NOT NULL REFERENCES webhooks (id) ON DELETE CASCADE,
    incident_id     BIGINT       NOT NULL REFERENCES incidents (id) ON DELETE CASCADE,
    event           VARCHAR(30)  NOT NULL,
    -- the JSON body exactly as it gets sent, so it shows the incident as it was when this happened
    payload         TEXT         NOT NULL,
    status          VARCHAR(10)  NOT NULL,
    attempts        INTEGER      NOT NULL DEFAULT 0,
    response_status INTEGER,
    error           VARCHAR(500),
    created_at      TIMESTAMPTZ  NOT NULL,
    last_attempt_at TIMESTAMPTZ,
    CONSTRAINT chk_webhook_deliveries_status CHECK (status IN ('PENDING', 'SENDING', 'SENT', 'FAILED')),
    CONSTRAINT chk_webhook_deliveries_event
        CHECK (event IN ('incident.opened', 'incident.reopened', 'incident.resolved', 'incident.reminder')),
    CONSTRAINT chk_webhook_deliveries_attempts CHECK (attempts >= 0)
);

-- the sender looks for waiting rows oldest first
CREATE INDEX idx_webhook_deliveries_pending ON webhook_deliveries (id) WHERE status IN ('PENDING', 'SENDING');
-- reminders look up the latest delivery for a webhook and incident
CREATE INDEX idx_webhook_deliveries_webhook_incident ON webhook_deliveries (webhook_id, incident_id, created_at DESC);
CREATE INDEX idx_webhook_deliveries_incident ON webhook_deliveries (incident_id);
