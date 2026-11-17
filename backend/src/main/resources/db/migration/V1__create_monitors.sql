CREATE TABLE monitors (
    id               BIGSERIAL PRIMARY KEY,
    name             VARCHAR(100)  NOT NULL,
    type             VARCHAR(10)   NOT NULL,
    target           VARCHAR(2048) NOT NULL,
    interval_seconds INTEGER       NOT NULL,
    timeout_ms       INTEGER       NOT NULL,
    expected_status  INTEGER,
    enabled          BOOLEAN       NOT NULL DEFAULT TRUE,
    created_at       TIMESTAMPTZ   NOT NULL,
    updated_at       TIMESTAMPTZ   NOT NULL,
    CONSTRAINT chk_monitors_type CHECK (type IN ('HTTP', 'TLS', 'DNS', 'TCP')),
    CONSTRAINT chk_monitors_interval CHECK (interval_seconds BETWEEN 30 AND 86400),
    CONSTRAINT chk_monitors_timeout CHECK (timeout_ms BETWEEN 100 AND 60000)
);

CREATE INDEX idx_monitors_enabled ON monitors (enabled);
