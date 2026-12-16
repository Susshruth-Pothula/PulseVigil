package io.github.susshruthpothula.pulsevigil.check;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CheckResultRepository extends JpaRepository<CheckResult, CheckResultId> {

    List<CheckResult> findByMonitorIdOrderByCheckedAtDesc(Long monitorId, Pageable pageable);

    List<CheckResult> findByMonitorIdAndCheckedAtAfter(Long monitorId, Instant after);

    @Query(value = """
            SELECT * FROM check_results
            WHERE monitor_id = :monitorId AND checked_at >= :from AND checked_at < :to
            ORDER BY checked_at, id
            LIMIT :limit
            """, nativeQuery = true)
    List<CheckResult> findRange(@Param("monitorId") long monitorId, @Param("from") Instant from,
                                @Param("to") Instant to, @Param("limit") int limit);

    @Query(value = """
            SELECT * FROM check_results
            WHERE monitor_id = :monitorId AND checked_at >= :from AND checked_at < :to
              AND (checked_at, id) > (:afterAt, :afterId)
            ORDER BY checked_at, id
            LIMIT :limit
            """, nativeQuery = true)
    List<CheckResult> findRangeAfter(@Param("monitorId") long monitorId, @Param("from") Instant from,
                                     @Param("to") Instant to, @Param("afterAt") Instant afterAt,
                                     @Param("afterId") UUID afterId, @Param("limit") int limit);
}
