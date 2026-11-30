package io.github.susshruthpothula.pulsevigil.incident;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/** A confirmed outage of one monitor, from the moment a majority of regions saw it down until it's back up. */
@Entity
@Table(name = "incidents")
public class Incident {

    static final int MAX_CAUSE_LENGTH = 500;

    /** The unique index that allows only one open incident per monitor (V8). */
    static final String ONE_OPEN_PER_MONITOR = "uq_incidents_one_open_per_monitor";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "monitor_id", nullable = false, updatable = false)
    private Long monitorId;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "down_regions", nullable = false, updatable = false)
    private int downRegions;

    @Column(name = "required_regions", nullable = false, updatable = false)
    private int requiredRegions;

    @Column(length = MAX_CAUSE_LENGTH, updatable = false)
    private String cause;

    protected Incident() {
    }

    public Incident(Long monitorId, Instant startedAt, int downRegions, int requiredRegions, String cause) {
        this.monitorId = monitorId;
        // Postgres keeps microseconds, so the saved value stays equal to this one
        this.startedAt = startedAt.truncatedTo(ChronoUnit.MICROS);
        this.downRegions = downRegions;
        this.requiredRegions = requiredRegions;
        this.cause = cause == null || cause.length() <= MAX_CAUSE_LENGTH ? cause : cause.substring(0, MAX_CAUSE_LENGTH);
    }

    public boolean isOpen() {
        return resolvedAt == null;
    }

    public void resolve(Instant at) {
        if (!isOpen()) {
            throw new IllegalStateException("Incident " + id + " is already resolved");
        }
        Instant resolved = at.truncatedTo(ChronoUnit.MICROS);
        if (resolved.isBefore(startedAt)) {
            throw new IllegalArgumentException("An incident can't be resolved before it started");
        }
        resolvedAt = resolved;
    }

    public Long getId() { return id; }
    public Long getMonitorId() { return monitorId; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getResolvedAt() { return resolvedAt; }
    public int getDownRegions() { return downRegions; }
    public int getRequiredRegions() { return requiredRegions; }
    public String getCause() { return cause; }
}
