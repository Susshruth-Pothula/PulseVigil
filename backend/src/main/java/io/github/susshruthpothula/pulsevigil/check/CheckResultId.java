package io.github.susshruthpothula.pulsevigil.check;

import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public class CheckResultId implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private UUID id;
    private Instant checkedAt;

    protected CheckResultId() {
    }

    public CheckResultId(UUID id, Instant checkedAt) {
        this.id = id;
        this.checkedAt = checkedAt;
    }

    public UUID getId() { return id; }
    public Instant getCheckedAt() { return checkedAt; }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof CheckResultId other)) {
            return false;
        }
        return Objects.equals(id, other.id) && Objects.equals(checkedAt, other.checkedAt);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, checkedAt);
    }
}
