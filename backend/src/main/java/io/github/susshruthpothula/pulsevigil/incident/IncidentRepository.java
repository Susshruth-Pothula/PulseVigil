package io.github.susshruthpothula.pulsevigil.incident;

import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface IncidentRepository extends JpaRepository<Incident, Long> {

    /** The open incident of a monitor, if it has one. There can't be more than one. */
    Optional<Incident> findByMonitorIdAndResolvedAtIsNull(Long monitorId);

    List<Incident> findByMonitorIdOrderByStartedAtDesc(Long monitorId, Pageable page);
}
