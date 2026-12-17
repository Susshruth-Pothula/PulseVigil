package io.github.susshruthpothula.pulsevigil.monitor;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Entity
@Table(name = "monitors")
public class Monitor {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private MonitorType type;

    @Column(nullable = false, length = 2048)
    private String target;

    @Column(name = "interval_seconds", nullable = false)
    private int intervalSeconds;

    @Column(name = "timeout_ms", nullable = false)
    private int timeoutMs;

    @Column(name = "expected_status")
    private Integer expectedStatus;

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(name = "on_status_page", nullable = false)
    private boolean onStatusPage;

    @Column(name = "next_check_at", nullable = false)
    private Instant nextCheckAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Monitor() {
    }

    public Monitor(String name, MonitorType type, String target, int intervalSeconds, int timeoutMs,
                   Integer expectedStatus, boolean enabled) {
        update(name, type, target, intervalSeconds, timeoutMs, expectedStatus, enabled);
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        createdAt = now;
        updatedAt = now;
    }

    public void update(String name, MonitorType type, String target, int intervalSeconds, int timeoutMs,
                       Integer expectedStatus, boolean enabled) {
        this.name = name;
        this.type = type;
        this.target = target;
        this.intervalSeconds = intervalSeconds;
        this.timeoutMs = timeoutMs;
        this.expectedStatus = expectedStatus;
        this.enabled = enabled;
        this.nextCheckAt = Instant.now();
        this.updatedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public void showOnStatusPage(boolean onStatusPage) {
        this.onStatusPage = onStatusPage;
    }

    public void scheduleNext(Instant nextCheckAt) {
        this.nextCheckAt = nextCheckAt;
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public MonitorType getType() { return type; }
    public String getTarget() { return target; }
    public int getIntervalSeconds() { return intervalSeconds; }
    public int getTimeoutMs() { return timeoutMs; }
    public Integer getExpectedStatus() { return expectedStatus; }
    public boolean isEnabled() { return enabled; }
    public boolean isOnStatusPage() { return onStatusPage; }
    public Instant getNextCheckAt() { return nextCheckAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
