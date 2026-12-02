CREATE TABLE webhooks (
    id               BIGSERIAL PRIMARY KEY,
    name             VARCHAR(100)  NOT NULL,
    url              VARCHAR(2048) NOT NULL,
    -- used to sign every request, so it has to be kept as it is (unlike API keys, which are only hashed)
    secret           VARCHAR(128)  NOT NULL,
    enabled          BOOLEAN       NOT NULL DEFAULT TRUE,
    -- how often to repeat the alert while an incident stays open and unacknowledged, null = never
    reminder_minutes INTEGER,
    created_at       TIMESTAMPTZ   NOT NULL,
    updated_at       TIMESTAMPTZ   NOT NULL,
    CONSTRAINT chk_webhooks_reminder CHECK (reminder_minutes BETWEEN 5 AND 1440)
);
