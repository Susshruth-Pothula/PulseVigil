CREATE TABLE incidents (
    id               BIGSERIAL PRIMARY KEY,
    monitor_id       BIGINT       NOT NULL REFERENCES monitors (id) ON DELETE CASCADE,
    started_at       TIMESTAMPTZ  NOT NULL,
    -- empty while the incident is still open
    resolved_at      TIMESTAMPTZ,
    -- how many regions saw it down when it was confirmed, and how many had to agree
    down_regions     INTEGER      NOT NULL,
    required_regions INTEGER      NOT NULL,
    -- an error from one of the failed checks, e.g. "Timed out after 5000 ms"
    cause            VARCHAR(500),
    CONSTRAINT chk_incidents_resolved_after_start CHECK (resolved_at IS NULL OR resolved_at >= started_at),
    CONSTRAINT chk_incidents_regions CHECK (required_regions > 0 AND down_regions >= required_regions)
);

-- A monitor can only have one open incident. If two instances try to open one at the same time,
-- the database rejects the second.
CREATE UNIQUE INDEX uq_incidents_one_open_per_monitor ON incidents (monitor_id) WHERE resolved_at IS NULL;

CREATE INDEX idx_incidents_monitor_started ON incidents (monitor_id, started_at DESC);
