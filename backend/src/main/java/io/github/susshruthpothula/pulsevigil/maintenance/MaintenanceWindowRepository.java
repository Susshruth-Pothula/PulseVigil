package io.github.susshruthpothula.pulsevigil.maintenance;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MaintenanceWindowRepository extends JpaRepository<MaintenanceWindow, Long> {

    String ACTIVE_SQL = "mw.starts_at <= CAST(:now AS timestamptz) AND mw.ends_at > CAST(:now AS timestamptz)";

    String UNDER_MAINTENANCE_SQL = " IN (SELECT mm.monitor_id FROM maintenance_window_monitors mm"
            + " JOIN maintenance_windows mw ON mw.id = mm.window_id WHERE " + ACTIVE_SQL + ")";

    String ACTIVE_JPQL = "w.startsAt <= :now AND w.endsAt > :now";

    String COVERS_CHECK_SQL = "mw.starts_at <= r.checked_at AND mw.ends_at > r.checked_at";

    String OVERLAPS_HOUR_SQL = "mw.starts_at < h.bucket + INTERVAL '1 hour' AND mw.ends_at > h.bucket";

    @Query(value = "SELECT CAST(:monitorId AS bigint)" + UNDER_MAINTENANCE_SQL, nativeQuery = true)
    boolean isUnderMaintenance(@Param("monitorId") long monitorId, @Param("now") Instant now);

    @Query(value = "SELECT m.id FROM monitors m WHERE m.id" + UNDER_MAINTENANCE_SQL, nativeQuery = true)
    List<Long> findMonitorIdsUnderMaintenance(@Param("now") Instant now);

    @Query("SELECT w FROM MaintenanceWindow w WHERE w.startsAt > :now ORDER BY w.startsAt DESC, w.id DESC")
    List<MaintenanceWindow> findUpcoming(@Param("now") Instant now, Pageable page);

    @Query("SELECT w FROM MaintenanceWindow w WHERE " + ACTIVE_JPQL + " ORDER BY w.startsAt DESC, w.id DESC")
    List<MaintenanceWindow> findActive(@Param("now") Instant now, Pageable page);

    @Query("SELECT w FROM MaintenanceWindow w WHERE w.endsAt <= :now ORDER BY w.startsAt DESC, w.id DESC")
    List<MaintenanceWindow> findEnded(@Param("now") Instant now, Pageable page);

    List<MaintenanceWindow> findAllByOrderByStartsAtDescIdDesc(Pageable page);

    @Query("""
            SELECT DISTINCT w FROM MaintenanceWindow w JOIN w.monitorIds m
            WHERE m IN :monitorIds AND w.endsAt > :now AND w.startsAt <= :until
            ORDER BY w.startsAt, w.id
            """)
    List<MaintenanceWindow> findCurrentOrStartingFor(@Param("monitorIds") Collection<Long> monitorIds,
                                                     @Param("now") Instant now, @Param("until") Instant until);
}
