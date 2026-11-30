package io.github.susshruthpothula.pulsevigil.incident;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * A confirmed outage of one monitor, from the moment a majority of regions saw it down until it's back up.
 * If it goes down again shortly after recovering, the same incident is reopened, so one unstable outage
 * stays one incident and {@code startedAt} is the start of the whole episode.
 */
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

    // the latest outage: set when it opens, updated when it's reopened
    @Column(name = "down_regions", nullable = false)
    private int downRegions;

    @Column(name = "required_regions", nullable = false)
    private int requiredRegions;

    @Column(length = MAX_CAUSE_LENGTH)
    private String cause;

    @Column(name = "reopen_count", nullable = false)
    private int reopenCount;

    @Column(name = "last_reopened_at")
    private Instant lastReopenedAt;

    @Column(name = "acknowledged_at")
    private Instant acknowledgedAt;

    @Column(name = "acknowledged_by", length = 50)
    private String acknowledgedBy;

    // Every update checks this and bumps it. If someone else changed the row first, the update fails
    // instead of silently overwriting their change.
    @Version
    private long version;

    protected Incident() {
    }

    public Incident(Long monitorId, Instant startedAt, int downRegions, int requiredRegions, String cause) {
        this.monitorId = monitorId;
        // Postgres keeps microseconds, so the saved value stays equal to this one
        this.startedAt = micros(startedAt);
        this.downRegions = downRegions;
        this.requiredRegions = requiredRegions;
        this.cause = cut(cause);
    }

    public boolean isOpen() {
        return resolvedAt == null;
    }

    public boolean isAcknowledged() {
        return acknowledgedAt != null;
    }

    public void resolve(Instant at) {
        if (!isOpen()) {
            throw new IllegalStateException("Incident " + id + " is already resolved");
        }
        Instant resolved = micros(at);
        if (resolved.isBefore(startedAt)) {
            throw new IllegalArgumentException("An incident can't be resolved before it started");
        }
        resolvedAt = resolved;
    }

    /** Opens a resolved incident again with the details of the new outage. The start time stays the same. */
    public void reopen(Instant at, int downRegions, int requiredRegions, String cause) {
        if (isOpen()) {
            throw new IllegalStateException("Incident " + id + " is still open");
        }
        Instant reopened = micros(at);
        if (reopened.isBefore(resolvedAt)) {
            throw new IllegalArgumentException("An incident can't be reopened before it was resolved");
        }
        resolvedAt = null;
        lastReopenedAt = reopened;
        reopenCount++;
        this.downRegions = downRegions;
        this.requiredRegions = requiredRegions;
        this.cause = cut(cause);
    }

    /**
     * Marks the incident as seen by someone. Only open incidents can be acknowledged. Acknowledging again
     * keeps the first acknowledgement and returns false.
     */
    public boolean acknowledge(String by, Instant at) {
        if (!isOpen()) {
            throw new IllegalStateException("Incident " + id + " is already resolved");
        }
        if (isAcknowledged()) {
            return false;
        }
        acknowledgedAt = micros(at);
        acknowledgedBy = by;
        return true;
    }

    private static Instant micros(Instant time) {
        return time.truncatedTo(ChronoUnit.MICROS);
    }

    private static String cut(String cause) {
        return cause == null || cause.length() <= MAX_CAUSE_LENGTH ? cause : cause.substring(0, MAX_CAUSE_LENGTH);
    }

    public Long getId() { return id; }
    public Long getMonitorId() { return monitorId; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getResolvedAt() { return resolvedAt; }
    public int getDownRegions() { return downRegions; }
    public int getRequiredRegions() { return requiredRegions; }
    public String getCause() { return cause; }
    public int getReopenCount() { return reopenCount; }
    public Instant getLastReopenedAt() { return lastReopenedAt; }
    public Instant getAcknowledgedAt() { return acknowledgedAt; }
    public String getAcknowledgedBy() { return acknowledgedBy; }
    public long getVersion() { return version; }
}
