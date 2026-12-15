package io.github.susshruthpothula.pulsevigil.monitor;

import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MonitorRepository extends JpaRepository<Monitor, Long> {

    List<Monitor> findAllByOrderByIdAsc();

    List<Monitor> findByEnabledTrueOrderByIdAsc();

    List<Monitor> findByIdGreaterThanOrderByIdAsc(long id, Pageable page);

    List<Monitor> findByOnStatusPageTrueAndEnabledTrueOrderByIdAsc();

    @Query(value = """
            SELECT * FROM monitors
            WHERE enabled AND next_check_at <= :now
            ORDER BY next_check_at
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<Monitor> findDueForUpdate(@Param("now") Instant now, @Param("limit") int limit);
}
