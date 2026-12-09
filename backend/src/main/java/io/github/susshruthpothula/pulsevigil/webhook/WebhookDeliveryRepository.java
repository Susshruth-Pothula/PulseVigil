package io.github.susshruthpothula.pulsevigil.webhook;

import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindowRepository;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface WebhookDeliveryRepository extends JpaRepository<WebhookDelivery, Long> {

    long countByStatus(WebhookDelivery.Status status);

    @Query(value = """
            SELECT d.id FROM webhook_deliveries d
            WHERE d.status = 'PENDING' AND d.next_attempt_at <= :now
              AND NOT EXISTS (
                  SELECT 1 FROM webhook_deliveries older
                  WHERE older.webhook_id = d.webhook_id AND older.incident_id = d.incident_id
                    AND older.id < d.id AND older.status = 'SENDING')
            ORDER BY d.next_attempt_at, d.id
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<Long> lockPending(@Param("now") Instant now, @Param("limit") int limit);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE WebhookDelivery d
            SET d.status = io.github.susshruthpothula.pulsevigil.webhook.WebhookDelivery.Status.SENDING,
                d.attempts = d.attempts + 1, d.lastAttemptAt = :now
            WHERE d.id IN :ids
            """)
    int markSending(@Param("ids") Collection<Long> ids, @Param("now") Instant now);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE WebhookDelivery d
            SET d.status = io.github.susshruthpothula.pulsevigil.webhook.WebhookDelivery.Status.PENDING,
                d.nextAttemptAt = :now
            WHERE d.status = io.github.susshruthpothula.pulsevigil.webhook.WebhookDelivery.Status.SENDING
              AND d.lastAttemptAt < :before AND d.createdAt <= :now AND d.attempts < :maxAttempts
            """)
    int releaseStuck(@Param("before") Instant before, @Param("now") Instant now,
                     @Param("maxAttempts") int maxAttempts);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE WebhookDelivery d
            SET d.status = io.github.susshruthpothula.pulsevigil.webhook.WebhookDelivery.Status.FAILED,
                d.nextAttemptAt = null,
                d.error = 'Stopped while sending and no attempts left'
            WHERE d.status = io.github.susshruthpothula.pulsevigil.webhook.WebhookDelivery.Status.SENDING
              AND d.lastAttemptAt < :before AND d.createdAt <= :now AND d.attempts >= :maxAttempts
            """)
    int failStuck(@Param("before") Instant before, @Param("now") Instant now, @Param("maxAttempts") int maxAttempts);

    boolean existsByWebhookIdAndIncidentIdAndIdGreaterThanAndStatus(Long webhookId, Long incidentId, Long id,
                                                                   WebhookDelivery.Status status);

    @Query(value = "SELECT pg_try_advisory_xact_lock(:key)", nativeQuery = true)
    boolean tryTransactionLock(@Param("key") long key);

    @Query(value = """
            SELECT w.id AS "webhookId", i.id AS "incidentId"
            FROM incidents i
            JOIN webhooks w ON w.enabled AND w.reminder_minutes IS NOT NULL
            WHERE i.resolved_at IS NULL
              AND i.acknowledged_at IS NULL
              AND COALESCE(i.last_reopened_at, i.started_at)
                  <= CAST(:now AS timestamptz) - make_interval(mins => w.reminder_minutes)
              AND NOT EXISTS (
                  SELECT 1 FROM webhook_deliveries d
                  WHERE d.webhook_id = w.id AND d.incident_id = i.id
                    AND (d.status IN ('PENDING', 'SENDING')
                         OR d.created_at > CAST(:now AS timestamptz) - make_interval(mins => w.reminder_minutes)))
              AND i.monitor_id NOT""" + MaintenanceWindowRepository.UNDER_MAINTENANCE_SQL + """

            ORDER BY i.id, w.id
            """, nativeQuery = true)
    List<DueReminder> findDueReminders(@Param("now") Instant now);

    interface DueReminder {
        Long getWebhookId();
        Long getIncidentId();
    }

    List<WebhookDelivery> findByIncidentIdOrderByIdAsc(Long incidentId);

    List<WebhookDelivery> findByWebhookIdOrderByIdAsc(Long webhookId);
}
