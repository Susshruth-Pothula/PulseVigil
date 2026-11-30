package io.github.susshruthpothula.pulsevigil.incident;

import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

// Lists are newest first. The id breaks ties between incidents that started at the same moment,
// so the order (and paging) is always the same.
public interface IncidentRepository extends JpaRepository<Incident, Long> {

    /** The open incident of a monitor, if it has one. There can't be more than one. */
    Optional<Incident> findByMonitorIdAndResolvedAtIsNull(Long monitorId);

    /** The monitor's newest incident, open or resolved. Used to decide whether to reopen it. */
    Optional<Incident> findFirstByMonitorIdOrderByStartedAtDescIdDesc(Long monitorId);

    List<Incident> findByMonitorIdOrderByStartedAtDescIdDesc(Long monitorId, Pageable page);

    List<Incident> findAllByOrderByStartedAtDescIdDesc(Pageable page);

    List<Incident> findByResolvedAtIsNullOrderByStartedAtDescIdDesc(Pageable page);

    List<Incident> findByResolvedAtIsNotNullOrderByStartedAtDescIdDesc(Pageable page);
}
