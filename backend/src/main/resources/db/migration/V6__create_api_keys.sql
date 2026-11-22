CREATE TABLE api_keys (
    id           BIGSERIAL PRIMARY KEY,
    user_id      BIGINT       NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    name         VARCHAR(100) NOT NULL,
    -- first characters of the key, only so people can tell their keys apart
    prefix       VARCHAR(11)  NOT NULL,
    -- SHA-256 of the key as hex; the key itself is never stored
    key_hash     VARCHAR(64)  NOT NULL,
    role         VARCHAR(10)  NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL,
    last_used_at TIMESTAMPTZ,
    revoked_at   TIMESTAMPTZ,
    CONSTRAINT uq_api_keys_hash UNIQUE (key_hash),
    CONSTRAINT chk_api_keys_role CHECK (role IN ('ADMIN', 'VIEWER'))
);

CREATE INDEX idx_api_keys_user ON api_keys (user_id);
