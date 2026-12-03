package io.github.susshruthpothula.pulsevigil.webhook;

import io.github.susshruthpothula.pulsevigil.incident.Incident;
import io.github.susshruthpothula.pulsevigil.incident.IncidentRepository;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Creates webhook deliveries. Nothing is sent here, {@link WebhookSender} does that in the background.
 *
 * <p>Reminder rule: while an incident is open and not acknowledged, a webhook with {@code reminder_minutes}
 * gets an {@code incident.reminder} once that many minutes have passed since the last alert it got for that
 * incident (or since the incident was opened or reopened, if that's later). The newest delivery counts no
 * matter whether it was sent or failed, so a receiver that's down gets at most one new reminder per interval,
 * not one every minute. Retrying a failed delivery is a separate thing.
 */
@Service
public class WebhookAlerts {

    private static final Logger log = LoggerFactory.getLogger(WebhookAlerts.class);

    // any fixed number works, it only has to be the same in every instance
    static final long REMINDER_LOCK_KEY = 7_301_036_437L;

    private final WebhookRepository webhooks;
    private final WebhookDeliveryRepository deliveries;
    private final IncidentRepository incidents;
    private final MonitorRepository monitors;
    private final JsonMapper jsonMapper;

    public WebhookAlerts(WebhookRepository webhooks, WebhookDeliveryRepository deliveries,
                         IncidentRepository incidents, MonitorRepository monitors, JsonMapper jsonMapper) {
        this.webhooks = webhooks;
        this.deliveries = deliveries;
        this.incidents = incidents;
        this.monitors = monitors;
        this.jsonMapper = jsonMapper;
    }

    /**
     * Adds a delivery for every enabled webhook. MANDATORY: it has to run inside the transaction that
     * changed the incident, so the alert and the change are saved together or not at all.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int incidentChanged(WebhookEvent event, Incident incident, Monitor monitor, Instant now) {
        List<Webhook> targets = webhooks.findByEnabledTrueOrderByIdAsc();
        if (targets.isEmpty()) {
            return 0;
        }
        String payload = payload(event, incident, monitor, now);
        for (Webhook webhook : targets) {
            deliveries.save(new WebhookDelivery(webhook.getId(), incident.getId(), event, payload, now));
        }
        log.debug("Queued {} for incident {} to {} webhooks", event.value(), incident.getId(), targets.size());
        return targets.size();
    }

    /**
     * Adds reminders that are due. The advisory lock lets only one instance do this at a time, and the
     * rule above (nothing waiting, interval passed since the newest delivery) makes running it again
     * right away add nothing. Returns how many reminders were added.
     */
    @Transactional
    public int queueDueReminders(Instant now) {
        if (!deliveries.tryTransactionLock(REMINDER_LOCK_KEY)) {
            return 0;
        }
        Instant at = now.truncatedTo(ChronoUnit.MICROS);
        Map<Long, String> payloads = new HashMap<>();
        int queued = 0;
        for (WebhookDeliveryRepository.DueReminder due : deliveries.findDueReminders(at)) {
            String payload = payloads.computeIfAbsent(due.getIncidentId(), id -> reminderPayload(id, at));
            if (payload == null) {
                continue;
            }
            deliveries.save(new WebhookDelivery(due.getWebhookId(), due.getIncidentId(), WebhookEvent.REMINDER,
                    payload, at));
            queued++;
        }
        if (queued > 0) {
            log.info("Queued {} incident reminders", queued);
        }
        return queued;
    }

    private String reminderPayload(long incidentId, Instant now) {
        return incidents.findById(incidentId)
                .map(incident -> payload(WebhookEvent.REMINDER, incident,
                        monitors.findById(incident.getMonitorId()).orElse(null), now))
                .orElse(null);
    }

    private String payload(WebhookEvent event, Incident incident, Monitor monitor, Instant now) {
        return jsonMapper.writeValueAsString(WebhookPayload.of(event, incident, monitor, now));
    }
}
