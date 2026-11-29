package io.github.susshruthpothula.pulsevigil.check;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.data.domain.Persistable;

@Entity
@Table(name = "check_results")
@IdClass(CheckResultId.class)
public class CheckResult implements Persistable<CheckResultId> {

    @Id
    private UUID id;

    @Id
    @Column(name = "checked_at", nullable = false, updatable = false)
    private Instant checkedAt;

    @Column(name = "monitor_id", nullable = false, updatable = false)
    private Long monitorId;

    // the region of the agent that ran the check
    @Column(nullable = false, updatable = false, length = 32)
    private String region;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private CheckStatus status;

    @Column(name = "response_time_ms", nullable = false)
    private int responseTimeMs;

    @Column(name = "status_code")
    private Integer statusCode;

    @Column(length = 500)
    private String error;

    // Ids are set here, so Spring Data can't tell a new row from an existing one by a null id.
    @Transient
    private boolean isNew = true;

    protected CheckResult() {
    }

    public CheckResult(Long monitorId, String region, Instant checkedAt, CheckStatus status, int responseTimeMs,
                       Integer statusCode, String error) {
        this.id = UUID.randomUUID();
        // Postgres stores microseconds, so drop anything finer to keep the key equal to the stored row.
        this.checkedAt = checkedAt.truncatedTo(ChronoUnit.MICROS);
        this.monitorId = monitorId;
        this.region = region;
        this.status = status;
        this.responseTimeMs = responseTimeMs;
        this.statusCode = statusCode;
        this.error = error;
    }

    @PostPersist
    @PostLoad
    void markNotNew() {
        isNew = false;
    }

    @Override
    public CheckResultId getId() {
        return new CheckResultId(id, checkedAt);
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    public UUID getResultId() { return id; }
    public Instant getCheckedAt() { return checkedAt; }
    public Long getMonitorId() { return monitorId; }
    public String getRegion() { return region; }
    public CheckStatus getStatus() { return status; }
    public int getResponseTimeMs() { return responseTimeMs; }
    public Integer getStatusCode() { return statusCode; }
    public String getError() { return error; }
}
