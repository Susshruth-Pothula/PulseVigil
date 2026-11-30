ALTER TABLE incidents
    -- how many times it went down again within the flap cooldown and was reopened
    ADD COLUMN reopen_count     INTEGER     NOT NULL DEFAULT 0,
    ADD COLUMN last_reopened_at TIMESTAMPTZ,
    -- who acknowledged it: a username, or api-key:<prefix>. Not a foreign key, so it stays if the user is deleted.
    ADD COLUMN acknowledged_at  TIMESTAMPTZ,
    ADD COLUMN acknowledged_by  VARCHAR(50),
    -- optimistic locking: every update checks and bumps it, so concurrent changes can't overwrite each other
    ADD COLUMN version          BIGINT      NOT NULL DEFAULT 0,
    ADD CONSTRAINT chk_incidents_reopen_count CHECK (reopen_count >= 0),
    ADD CONSTRAINT chk_incidents_reopened_after_start CHECK (last_reopened_at IS NULL OR last_reopened_at >= started_at),
    ADD CONSTRAINT chk_incidents_acknowledged_together CHECK ((acknowledged_at IS NULL) = (acknowledged_by IS NULL));

-- same order as the queries (newest first, id breaks ties), for one monitor and across all monitors
DROP INDEX idx_incidents_monitor_started;
CREATE INDEX idx_incidents_monitor_started ON incidents (monitor_id, started_at DESC, id DESC);
CREATE INDEX idx_incidents_started ON incidents (started_at DESC, id DESC);
