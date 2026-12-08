package io.github.susshruthpothula.pulsevigil.webhook;

import io.github.susshruthpothula.pulsevigil.incident.Incident;
import io.github.susshruthpothula.pulsevigil.incident.IncidentRepository;
import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindowRepository;
import io.github.susshruthpothula.pulsevigil.metrics.PulsevigilMetrics;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import javax.net.ssl.SSLException;
import org.apache.hc.client5.http.HttpHostConnectException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends waiting deliveries: takes a batch (PENDING -> SENDING) in one short transaction, sends them outside
 * any transaction, then saves each result:
 * <ul>
 *   <li>2xx: SENT,</li>
 *   <li>a failure worth retrying (network error, timeout, 408, 429, 5xx) with attempts left: back to PENDING
 *       with a later {@code next_attempt_at}, see {@link WebhookRetryPolicy},</li>
 *   <li>anything else, or out of attempts: FAILED.</li>
 * </ul>
 * Right before sending, a delivery that no longer makes sense is given up: a newer alert for the same webhook
 * and incident was already sent (an old "opened" must not arrive after "resolved"; every body has the whole
 * incident state, so the receiver already knows), or it's a reminder and the incident was acknowledged or
 * resolved meanwhile. A newer alert that's still waiting or failed doesn't make the older one pointless.
 *
 * <p>Order: deliveries for the same webhook and incident in one batch are sent one after another, oldest
 * first; different ones in parallel. A row isn't taken while an older one for the same pair is being sent.
 *
 * <p>A request can arrive twice in rare cases (an instance dies after sending but before saving the result,
 * and the row goes back to PENDING after {@code stuck-after}). Receivers can drop duplicates by the
 * X-PulseVigil-Delivery header.
 */
@Service
public class WebhookSender {

    private static final Logger log = LoggerFactory.getLogger(WebhookSender.class);

    static final String EVENT_HEADER = "X-PulseVigil-Event";
    static final String DELIVERY_HEADER = "X-PulseVigil-Delivery";
    static final String TIMESTAMP_HEADER = "X-PulseVigil-Timestamp";
    static final String SIGNATURE_HEADER = "X-PulseVigil-Signature";

    private final WebhookDeliveryRepository deliveries;
    private final WebhookRepository webhooks;
    private final IncidentRepository incidents;
    private final MaintenanceWindowRepository maintenance;
    private final WebhookHttpClient client;
    private final WebhookRetryPolicy retryPolicy;
    private final TransactionTemplate transaction;
    private final int batchSize;
    private final Duration stuckAfter;
    private final PulsevigilMetrics metrics;

    @Autowired
    public WebhookSender(WebhookDeliveryRepository deliveries, WebhookRepository webhooks,
                         IncidentRepository incidents, MaintenanceWindowRepository maintenance,
                         PlatformTransactionManager transactionManager,
                         @Value("${pulsevigil.webhooks.batch-size}") int batchSize,
                         @Value("${pulsevigil.webhooks.stuck-after}") Duration stuckAfter,
                         @Value("${pulsevigil.webhooks.connect-timeout}") Duration connectTimeout,
                         @Value("${pulsevigil.webhooks.request-timeout}") Duration requestTimeout,
                         @Value("${pulsevigil.webhooks.allow-private-addresses}") boolean allowPrivate,
                         @Value("${pulsevigil.webhooks.retry.max-attempts}") int maxAttempts,
                         @Value("${pulsevigil.webhooks.retry.initial-delay}") Duration initialDelay,
                         @Value("${pulsevigil.webhooks.retry.multiplier}") double multiplier,
                         @Value("${pulsevigil.webhooks.retry.max-delay}") Duration maxDelay,
                         PulsevigilMetrics metrics) {
        this(deliveries, webhooks, incidents, maintenance, transactionManager, batchSize, stuckAfter,
                new WebhookHttpClient(connectTimeout, requestTimeout, allowPrivate),
                new WebhookRetryPolicy(maxAttempts, initialDelay, multiplier, maxDelay), metrics);
    }

    WebhookSender(WebhookDeliveryRepository deliveries, WebhookRepository webhooks, IncidentRepository incidents,
                  MaintenanceWindowRepository maintenance, PlatformTransactionManager transactionManager,
                  int batchSize, Duration stuckAfter, WebhookHttpClient client, WebhookRetryPolicy retryPolicy,
                  PulsevigilMetrics metrics) {
        this.metrics = metrics;
        this.deliveries = deliveries;
        this.webhooks = webhooks;
        this.incidents = incidents;
        this.maintenance = maintenance;
        this.transaction = new TransactionTemplate(transactionManager);
        this.batchSize = batchSize;
        this.stuckAfter = stuckAfter;
        this.client = client;
        this.retryPolicy = retryPolicy;
    }

    /** Sends one batch of due deliveries and waits for it. Returns how many were attempted. */
    public int sendPending(Instant now) {
        List<Long> ids = transaction.execute(status -> {
            Instant before = now.minus(stuckAfter);
            int released = deliveries.releaseStuck(before, now, retryPolicy.maxAttempts());
            int givenUp = deliveries.failStuck(before, now, retryPolicy.maxAttempts());
            if (released + givenUp > 0) {
                log.warn("{} webhook deliveries were stuck in SENDING: {} queued again, {} given up",
                        released + givenUp, released, givenUp);
            }
            List<Long> claimed = deliveries.lockPending(now, batchSize);
            if (!claimed.isEmpty()) {
                deliveries.markSending(claimed, now);
            }
            return claimed;
        });
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        // Same webhook and incident: one after another, oldest first, so they arrive in order.
        // Each group gets its own virtual thread, so a slow receiver doesn't hold up the rest.
        // close() waits for all of them.
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (List<Long> group : inOrderPerWebhookAndIncident(ids)) {
                executor.submit(() -> group.forEach(id -> deliver(id, now)));
            }
        }
        return ids.size();
    }

    private List<List<Long>> inOrderPerWebhookAndIncident(List<Long> ids) {
        Map<List<Long>, List<Long>> groups = new LinkedHashMap<>();
        deliveries.findAllById(ids).stream()
                .sorted(Comparator.comparing(WebhookDelivery::getId))
                .forEach(delivery -> groups.computeIfAbsent(
                                List.of(delivery.getWebhookId(), delivery.getIncidentId()), key -> new ArrayList<>())
                        .add(delivery.getId()));
        return List.copyOf(groups.values());
    }

    void deliver(long id, Instant now) {
        Optional<WebhookDelivery> found = deliveries.findById(id);
        // gone means its webhook or incident was deleted meanwhile
        if (found.isEmpty()) {
            return;
        }
        WebhookDelivery delivery = found.get();
        Optional<Webhook> webhook = webhooks.findById(delivery.getWebhookId());
        if (webhook.isEmpty()) {
            return;
        }
        String skipReason = reasonToSkip(webhook.get(), delivery, now);
        if (skipReason != null) {
            save(id, attempt -> attempt.markFailed(null, skipReason));
            if (!webhook.get().isEnabled()) {
                metrics.webhookAttempt(PulsevigilMetrics.WebhookOutcome.FAILED);
            }
            log.info("Did not send {} for incident {} to webhook {} ({}): {}", delivery.getEvent(),
                    delivery.getIncidentId(), webhook.get().getId(), webhook.get().getName(), skipReason);
            return;
        }

        Result result = metrics.webhookDelivery().record(() -> send(webhook.get(), delivery));
        int attempts = delivery.getAttempts();
        if (result.error() == null) {
            save(id, attempt -> attempt.markSent(result.status()));
            metrics.webhookAttempt(PulsevigilMetrics.WebhookOutcome.SENT);
            log.info("Sent {} for incident {} to webhook {} ({})", delivery.getEvent(), delivery.getIncidentId(),
                    webhook.get().getId(), webhook.get().getName());
            return;
        }
        Optional<Instant> retryAt = result.retryable()
                ? retryPolicy.nextAttempt(attempts, now, result.retryAfter())
                : Optional.empty();
        // never the URL in logs or errors, it can have a token in it
        if (retryAt.isPresent()) {
            save(id, attempt -> attempt.retryAt(retryAt.get(), result.status(), result.error()));
            metrics.webhookAttempt(PulsevigilMetrics.WebhookOutcome.RETRY);
            log.warn("Webhook {} ({}) failed for {} of incident {}: {}, retrying in {} (attempt {} of {})",
                    webhook.get().getId(), webhook.get().getName(), delivery.getEvent(), delivery.getIncidentId(),
                    result.error(), readable(Duration.between(now, retryAt.get())), attempts,
                    retryPolicy.maxAttempts());
        } else {
            String error = result.retryable()
                    ? result.error() + " (gave up after " + attempts + " attempts)"
                    : result.error();
            save(id, attempt -> attempt.markFailed(result.status(), error));
            metrics.webhookAttempt(PulsevigilMetrics.WebhookOutcome.FAILED);
            log.warn("Webhook {} ({}) failed for {} of incident {}: {}", webhook.get().getId(),
                    webhook.get().getName(), delivery.getEvent(), delivery.getIncidentId(), error);
        }
    }

    // "30s", "8m", "1h" for the logs
    static String readable(Duration delay) {
        long seconds = Math.round(delay.toMillis() / 1000.0);
        if (seconds < 90) {
            return seconds + "s";
        }
        long minutes = Math.round(seconds / 60.0);
        return minutes < 90 ? minutes + "m" : Math.round(minutes / 60.0) + "h";
    }

    // checked right before every attempt, the first one included
    private String reasonToSkip(Webhook webhook, WebhookDelivery delivery, Instant now) {
        if (!webhook.isEnabled()) {
            return "Webhook is disabled";
        }
        if (deliveries.existsByWebhookIdAndIncidentIdAndIdGreaterThanAndStatus(delivery.getWebhookId(),
                delivery.getIncidentId(), delivery.getId(), WebhookDelivery.Status.SENT)) {
            return "Superseded by a newer alert for this incident that was already sent";
        }
        if (WebhookEvent.REMINDER.value().equals(delivery.getEvent())) {
            Optional<Incident> incident = incidents.findById(delivery.getIncidentId());
            if (incident.isEmpty() || !incident.get().isOpen() || incident.get().isAcknowledged()) {
                return "Reminder no longer needed, the incident was acknowledged or resolved";
            }
            // queued just before a window started: checked again here, it may have started since
            if (maintenance.isUnderMaintenance(incident.get().getMonitorId(), now)) {
                return "Reminder not sent, the monitor is under maintenance";
            }
        }
        return null;
    }

    private Result send(Webhook webhook, WebhookDelivery delivery) {
        long timestamp = Instant.now().getEpochSecond();
        Map<String, String> headers = Map.of(
                EVENT_HEADER, delivery.getEvent(),
                DELIVERY_HEADER, String.valueOf(delivery.getId()),
                TIMESTAMP_HEADER, String.valueOf(timestamp),
                SIGNATURE_HEADER, WebhookSigner.sign(webhook.getSecret(), timestamp, delivery.getPayload()));
        try {
            WebhookHttpClient.Response response = client.post(webhook.getUrl(), headers, delivery.getPayload());
            int status = response.status();
            if (status >= 200 && status < 300) {
                return new Result(status, null, false, null);
            }
            // only these two promise anything with Retry-After; dates in it are real time
            Duration retryAfter = status == 429 || status == 503
                    ? WebhookRetryPolicy.parseRetryAfter(response.retryAfter(), Instant.now())
                    : null;
            return new Result(status, "HTTP " + status, WebhookRetryPolicy.isRetryableStatus(status), retryAfter);
        } catch (GuardedDnsResolver.BlockedAddressException e) {
            // the address won't become allowed by waiting
            return new Result(null, e.getMessage(), false, null);
        } catch (IOException e) {
            return new Result(null, describe(e), true, null);
        } catch (RuntimeException e) {
            // e.g. a URL the client can't parse, should not get past validation
            return new Result(null, "Could not send: " + e.getClass().getSimpleName(), false, null);
        }
    }

    // short and without the URL, this is stored and logged
    static String describe(IOException e) {
        if (e instanceof GuardedDnsResolver.BlockedAddressException) {
            return e.getMessage();
        }
        if (e instanceof UnknownHostException) {
            return "Unknown host";
        }
        if (e instanceof HttpHostConnectException) {
            return "Connection refused";
        }
        if (e instanceof InterruptedIOException) {
            // socket and connect timeouts, and our own cancel after request-timeout
            return "Timed out";
        }
        if (e instanceof SSLException) {
            return "TLS error: " + e.getMessage();
        }
        return e.getClass().getSimpleName() + (e.getMessage() != null ? ": " + e.getMessage() : "");
    }

    private void save(long id, Consumer<WebhookDelivery> change) {
        transaction.executeWithoutResult(status -> deliveries.findById(id).ifPresent(change));
    }

    @PreDestroy
    void close() throws IOException {
        client.close();
    }

    private record Result(Integer status, String error, boolean retryable, Duration retryAfter) {
    }
}
