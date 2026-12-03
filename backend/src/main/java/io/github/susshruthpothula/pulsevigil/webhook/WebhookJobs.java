package io.github.susshruthpothula.pulsevigil.webhook;

import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Sends webhook deliveries and queues reminders. Runs with the incident detector, so not in the agents. */
@Component
@ConditionalOnProperty(name = "pulsevigil.incidents.enabled", havingValue = "true", matchIfMissing = true)
public class WebhookJobs {

    private static final Logger log = LoggerFactory.getLogger(WebhookJobs.class);

    private final WebhookSender sender;
    private final WebhookAlerts alerts;

    public WebhookJobs(WebhookSender sender, WebhookAlerts alerts) {
        this.sender = sender;
        this.alerts = alerts;
    }

    @Scheduled(fixedDelayString = "${pulsevigil.webhooks.send-interval-ms}")
    public void send() {
        try {
            sender.sendPending(Instant.now());
        } catch (RuntimeException e) {
            log.warn("Sending webhooks failed: {}", e.getMessage());
        }
    }

    @Scheduled(fixedDelayString = "${pulsevigil.webhooks.reminder-interval-ms}")
    public void reminders() {
        try {
            alerts.queueDueReminders(Instant.now());
        } catch (RuntimeException e) {
            log.warn("Queueing webhook reminders failed: {}", e.getMessage());
        }
    }
}
