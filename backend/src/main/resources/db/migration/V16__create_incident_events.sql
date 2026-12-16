CREATE FUNCTION incident_event_votes_valid(votes JSONB) RETURNS BOOLEAN
    LANGUAGE sql IMMUTABLE
AS $$
SELECT CASE
           WHEN jsonb_typeof(votes) <> 'array' THEN false
           ELSE NOT EXISTS (
               SELECT 1
               FROM jsonb_array_elements(votes) AS vote
               WHERE jsonb_typeof(vote) <> 'object'
                  OR jsonb_typeof(vote -> 'region') IS DISTINCT FROM 'string'
                  OR jsonb_typeof(vote -> 'state') IS DISTINCT FROM 'string'
                  OR vote ->> 'state' NOT IN ('UP', 'DOWN', 'STALE', 'NO_DATA'))
       END
$$;

CREATE TABLE incident_events (
    id               BIGSERIAL    PRIMARY KEY,
    incident_id      BIGINT       NOT NULL REFERENCES incidents (id) ON DELETE CASCADE,
    kind             VARCHAR(20)  NOT NULL,
    at               TIMESTAMPTZ  NOT NULL,
    up_regions       INTEGER,
    down_regions     INTEGER,
    required_regions INTEGER,
    window_ms        BIGINT,
    votes            JSONB,
    actor            VARCHAR(50),
    backfilled       BOOLEAN      NOT NULL DEFAULT false,
    CONSTRAINT chk_incident_events_kind CHECK (kind IN ('OPENED', 'REOPENED', 'RESOLVED', 'ACKNOWLEDGED')),
    CONSTRAINT chk_incident_events_votes CHECK (votes IS NULL OR incident_event_votes_valid(votes)),
    CONSTRAINT chk_incident_events_actor CHECK ((kind = 'ACKNOWLEDGED') = (actor IS NOT NULL)),
    CONSTRAINT chk_incident_events_regions CHECK (
        (up_regions IS NULL OR up_regions >= 0)
        AND (down_regions IS NULL OR down_regions >= 0)
        AND (required_regions IS NULL OR required_regions > 0)),
    CONSTRAINT chk_incident_events_window CHECK (window_ms IS NULL OR window_ms > 0),
    CONSTRAINT chk_incident_events_evidence CHECK (NOT backfilled OR (votes IS NULL AND up_regions IS NULL AND window_ms IS NULL))
);

CREATE INDEX idx_incident_events_incident ON incident_events (incident_id, at, id);

CREATE UNIQUE INDEX uq_incident_events_one_acknowledgement ON incident_events (incident_id) WHERE kind = 'ACKNOWLEDGED';

INSERT INTO incident_events (incident_id, kind, at, down_regions, required_regions, backfilled)
SELECT id, 'OPENED', started_at,
       CASE WHEN reopen_count = 0 THEN down_regions END,
       CASE WHEN reopen_count = 0 THEN required_regions END,
       true
FROM incidents
ORDER BY id;

INSERT INTO incident_events (incident_id, kind, at, backfilled)
SELECT id, 'RESOLVED', resolved_at, true
FROM incidents
WHERE resolved_at IS NOT NULL
ORDER BY id;

INSERT INTO incident_events (incident_id, kind, at, actor, backfilled)
SELECT id, 'ACKNOWLEDGED', acknowledged_at, acknowledged_by, true
FROM incidents
WHERE acknowledged_at IS NOT NULL
ORDER BY id;
