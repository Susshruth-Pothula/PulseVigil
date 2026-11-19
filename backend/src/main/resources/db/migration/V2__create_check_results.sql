CREATE EXTENSION IF NOT EXISTS timescaledb;

CREATE TABLE check_results (
    id               UUID         NOT NULL,
    monitor_id       BIGINT       NOT NULL REFERENCES monitors (id) ON DELETE CASCADE,
    checked_at       TIMESTAMPTZ  NOT NULL,
    status           VARCHAR(10)  NOT NULL,
    response_time_ms INTEGER      NOT NULL,
    status_code      INTEGER,
    error            VARCHAR(500),
    PRIMARY KEY (id, checked_at),
    CONSTRAINT chk_check_results_status CHECK (status IN ('UP', 'DOWN'))
);

SELECT create_hypertable('check_results', by_range('checked_at'));

CREATE INDEX idx_check_results_monitor_time ON check_results (monitor_id, checked_at DESC);
