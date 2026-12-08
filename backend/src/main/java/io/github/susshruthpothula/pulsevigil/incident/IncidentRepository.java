package io.github.susshruthpothula.pulsevigil.incident;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface IncidentRepository extends JpaRepository<Incident, Long> {

    long countByResolvedAtIsNull();

    List<Incident> findByMonitorIdInAndResolvedAtIsNull(Collection<Long> monitorIds);

    @Query("""
            SELECT i FROM Incident i
            WHERE i.monitorId IN :monitorIds AND (i.resolvedAt IS NULL OR i.resolvedAt > :since)
            ORDER BY i.startedAt DESC, i.id DESC
            """)
    List<Incident> findRecentForMonitors(@Param("monitorIds") Collection<Long> monitorIds,
                                         @Param("since") Instant since, Pageable page);

    Optional<Incident> findByMonitorIdAndResolvedAtIsNull(Long monitorId);

    Optional<Incident> findFirstByMonitorIdOrderByStartedAtDescIdDesc(Long monitorId);

    List<Incident> findByMonitorIdOrderByStartedAtDescIdDesc(Long monitorId, Pageable page);

    List<Incident> findAllByOrderByStartedAtDescIdDesc(Pageable page);

    List<Incident> findByResolvedAtIsNullOrderByStartedAtDescIdDesc(Pageable page);

    List<Incident> findByResolvedAtIsNotNullOrderByStartedAtDescIdDesc(Pageable page);
}
