package io.github.susshruthpothula.pulsevigil.maintenance;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.hibernate.annotations.BatchSize;

@Entity
@Table(name = "maintenance_windows")
public class MaintenanceWindow {

    public enum Status { UPCOMING, ACTIVE, ENDED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String title;

    @Column(name = "starts_at", nullable = false)
    private Instant startsAt;

    @Column(name = "ends_at", nullable = false)
    private Instant endsAt;

    @Column(name = "created_by", nullable = false, length = 50, updatable = false)
    private String createdBy;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "maintenance_window_monitors", joinColumns = @JoinColumn(name = "window_id"))
    @Column(name = "monitor_id", nullable = false)
    @BatchSize(size = 50)
    private Set<Long> monitorIds = new HashSet<>();

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    protected MaintenanceWindow() {
    }

    public MaintenanceWindow(String title, Instant startsAt, Instant endsAt, Collection<Long> monitorIds,
                             String createdBy) {
        this.createdBy = createdBy;
        set(title, startsAt, endsAt, monitorIds);
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public Status statusAt(Instant now) {
        if (now.isBefore(startsAt)) {
            return Status.UPCOMING;
        }
        return now.isBefore(endsAt) ? Status.ACTIVE : Status.ENDED;
    }

    public boolean isActiveAt(Instant now) {
        return statusAt(now) == Status.ACTIVE;
    }

    public void update(String title, Instant startsAt, Instant endsAt, Collection<Long> monitorIds) {
        set(title, startsAt, endsAt, monitorIds);
    }

    public boolean end(Instant now) {
        return switch (statusAt(now)) {
            case ACTIVE -> {
                endsAt = micros(now);
                yield true;
            }
            case ENDED -> false;
            case UPCOMING -> throw new IllegalStateException("Maintenance window " + id + " hasn't started yet");
        };
    }

    private void set(String title, Instant startsAt, Instant endsAt, Collection<Long> monitorIds) {
        this.title = title;
        this.startsAt = micros(startsAt);
        this.endsAt = micros(endsAt);
        this.monitorIds.retainAll(monitorIds);
        this.monitorIds.addAll(monitorIds);
    }

    private static Instant micros(Instant time) {
        return time.truncatedTo(ChronoUnit.MICROS);
    }

    public Long getId() { return id; }
    public String getTitle() { return title; }
    public Instant getStartsAt() { return startsAt; }
    public Instant getEndsAt() { return endsAt; }
    public String getCreatedBy() { return createdBy; }
    public List<Long> getMonitorIds() { return monitorIds.stream().sorted().toList(); }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public long getVersion() { return version; }
}
