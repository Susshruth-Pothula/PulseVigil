-- A planned time when some monitors are expected to be down. Checks keep running, but no incident opens
-- or reopens for those monitors, so no alerts go out. A window covers starts_at up to, not including, ends_at.
CREATE TABLE maintenance_windows (
    id         BIGSERIAL PRIMARY KEY,
    title      VARCHAR(100) NOT NULL,
    starts_at  TIMESTAMPTZ  NOT NULL,
    ends_at    TIMESTAMPTZ  NOT NULL,
    -- a username, or api-key:<prefix>. Not a foreign key, so it stays if the user is deleted.
    created_by VARCHAR(50)  NOT NULL,
    created_at TIMESTAMPTZ  NOT NULL,
    updated_at TIMESTAMPTZ  NOT NULL,
    -- optimistic locking, so ending a window and editing it at the same moment can't overwrite each other
    version    BIGINT       NOT NULL DEFAULT 0,
    -- equal only when a window was ended at the very moment it started, then it covers no time at all
    CONSTRAINT chk_maintenance_windows_end_after_start CHECK (ends_at >= starts_at)
);

CREATE TABLE maintenance_window_monitors (
    window_id  BIGINT NOT NULL REFERENCES maintenance_windows (id) ON DELETE CASCADE,
    monitor_id BIGINT NOT NULL REFERENCES monitors (id) ON DELETE CASCADE,
    PRIMARY KEY (window_id, monitor_id)
);

-- "is this monitor under maintenance now" starts from the monitor
CREATE INDEX idx_maintenance_window_monitors_monitor ON maintenance_window_monitors (monitor_id);
-- active windows have ends_at in the future, which is a small part of the table
CREATE INDEX idx_maintenance_windows_ends ON maintenance_windows (ends_at);
-- the list, newest first
CREATE INDEX idx_maintenance_windows_starts ON maintenance_windows (starts_at DESC, id DESC);
