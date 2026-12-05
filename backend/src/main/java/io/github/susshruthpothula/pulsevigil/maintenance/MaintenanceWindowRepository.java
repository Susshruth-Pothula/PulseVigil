package io.github.susshruthpothula.pulsevigil.maintenance;

import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MaintenanceWindowRepository extends JpaRepository<MaintenanceWindow, Long> {

    /*
     * When a window is active, written once for SQL and once for JPQL, and used by every query that asks.
     * Start included, end not: the same rule as MaintenanceWindow.statusAt. The SQL one expects the window
     * as "mw" and the time as :now, the JPQL one the window as "w".
     */

    /** SQL: window {@code mw} is active at {@code :now}. Also used by the webhook reminder query. */
    String ACTIVE_SQL = "mw.starts_at <= CAST(:now AS timestamptz) AND mw.ends_at > CAST(:now AS timestamptz)";

    /** SQL: monitor {@code <column>} is in an active window at {@code :now}. Put the monitor column in front. */
    String UNDER_MAINTENANCE_SQL = " IN (SELECT mm.monitor_id FROM maintenance_window_monitors mm"
            + " JOIN maintenance_windows mw ON mw.id = mm.window_id WHERE " + ACTIVE_SQL + ")";

    String ACTIVE_JPQL = "w.startsAt <= :now AND w.endsAt > :now";

    /** SQL: window {@code mw} covers check result {@code r}. For uptime over raw results. */
    String COVERS_CHECK_SQL = "mw.starts_at <= r.checked_at AND mw.ends_at > r.checked_at";

    /**
     * SQL: window {@code mw} overlaps any part of the hourly rollup bucket {@code h}, i.e. of
     * [bucket, bucket + 1 hour). For uptime over hourly rollups, where a touched hour is left out whole.
     */
    String OVERLAPS_HOUR_SQL = "mw.starts_at < h.bucket + INTERVAL '1 hour' AND mw.ends_at > h.bucket";

    @Query(value = "SELECT CAST(:monitorId AS bigint)" + UNDER_MAINTENANCE_SQL, nativeQuery = true)
    boolean isUnderMaintenance(@Param("monitorId") long monitorId, @Param("now") Instant now);

    /** All monitors in an active window, for the monitor list: one query instead of one per monitor. */
    @Query(value = "SELECT m.id FROM monitors m WHERE m.id" + UNDER_MAINTENANCE_SQL, nativeQuery = true)
    List<Long> findMonitorIdsUnderMaintenance(@Param("now") Instant now);

    @Query("SELECT w FROM MaintenanceWindow w WHERE w.startsAt > :now ORDER BY w.startsAt DESC, w.id DESC")
    List<MaintenanceWindow> findUpcoming(@Param("now") Instant now, Pageable page);

    @Query("SELECT w FROM MaintenanceWindow w WHERE " + ACTIVE_JPQL + " ORDER BY w.startsAt DESC, w.id DESC")
    List<MaintenanceWindow> findActive(@Param("now") Instant now, Pageable page);

    @Query("SELECT w FROM MaintenanceWindow w WHERE w.endsAt <= :now ORDER BY w.startsAt DESC, w.id DESC")
    List<MaintenanceWindow> findEnded(@Param("now") Instant now, Pageable page);

    List<MaintenanceWindow> findAllByOrderByStartsAtDescIdDesc(Pageable page);
}
