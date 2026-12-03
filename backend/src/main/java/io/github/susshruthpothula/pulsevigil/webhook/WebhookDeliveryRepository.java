package io.github.susshruthpothula.pulsevigil.webhook;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface WebhookDeliveryRepository extends JpaRepository<WebhookDelivery, Long> {

    /**
     * Waiting deliveries, oldest first. SKIP LOCKED: rows another instance is claiming right now are left to it.
     * Only rows created up to {@code now}, so tests that run "in the past" never pick up real rows.
     */
    @Query(value = """
            SELECT id FROM webhook_deliveries
            WHERE status = 'PENDING' AND created_at <= :now
            ORDER BY id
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

    /** Rows left in SENDING by an instance that stopped mid-send go back in the queue. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE WebhookDelivery d
            SET d.status = io.github.susshruthpothula.pulsevigil.webhook.WebhookDelivery.Status.PENDING
            WHERE d.status = io.github.susshruthpothula.pulsevigil.webhook.WebhookDelivery.Status.SENDING
              AND d.lastAttemptAt < :before AND d.createdAt <= :now
            """)
    int releaseStuck(@Param("before") Instant before, @Param("now") Instant now);

    /** Only one instance at a time looks for due reminders. Released when the transaction ends. */
    @Query(value = "SELECT pg_try_advisory_xact_lock(:key)", nativeQuery = true)
    boolean tryTransactionLock(@Param("key") long key);

    /**
     * Webhook and incident pairs that need a reminder now. The incident is open and not acknowledged, the
     * webhook is enabled and has reminders on, and its reminder interval has passed since the later of
     * <ul>
     *   <li>when the incident was opened or last reopened, and</li>
     *   <li>the newest delivery of any event to this webhook for this incident, whether it worked or not.</li>
     * </ul>
     * A pair that still has a delivery waiting or being sent never gets another one.
     */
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
