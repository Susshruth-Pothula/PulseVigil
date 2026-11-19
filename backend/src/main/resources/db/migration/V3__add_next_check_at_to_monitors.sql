ALTER TABLE monitors ADD COLUMN next_check_at TIMESTAMPTZ NOT NULL DEFAULT now();

CREATE INDEX idx_monitors_next_check ON monitors (next_check_at) WHERE enabled;
