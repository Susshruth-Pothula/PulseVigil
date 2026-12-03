-- When a waiting delivery may be sent. Starts as created_at, moves later after each failed attempt that
-- will be retried. FAILED now means "gave up" (or not worth retrying).
ALTER TABLE webhook_deliveries ADD COLUMN next_attempt_at TIMESTAMPTZ;

UPDATE webhook_deliveries
SET next_attempt_at = COALESCE(last_attempt_at, created_at)
WHERE status IN ('PENDING', 'SENDING');

ALTER TABLE webhook_deliveries
    ADD CONSTRAINT chk_webhook_deliveries_next_attempt CHECK (status <> 'PENDING' OR next_attempt_at IS NOT NULL);

-- the sender takes waiting rows whose time has come, earliest first
DROP INDEX idx_webhook_deliveries_pending;
CREATE INDEX idx_webhook_deliveries_pending ON webhook_deliveries (next_attempt_at, id) WHERE status = 'PENDING';
CREATE INDEX idx_webhook_deliveries_sending ON webhook_deliveries (last_attempt_at) WHERE status = 'SENDING';
