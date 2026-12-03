package io.github.susshruthpothula.pulsevigil.webhook;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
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
 * Sends waiting deliveries: takes a batch (PENDING -> SENDING) in one short transaction, sends them in
 * parallel outside any transaction, then saves each result (SENT or FAILED). One attempt per delivery.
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
    private final WebhookHttpClient client;
    private final TransactionTemplate transaction;
    private final int batchSize;
    private final Duration stuckAfter;

    @Autowired
    public WebhookSender(WebhookDeliveryRepository deliveries, WebhookRepository webhooks,
                         PlatformTransactionManager transactionManager,
                         @Value("${pulsevigil.webhooks.batch-size}") int batchSize,
                         @Value("${pulsevigil.webhooks.stuck-after}") Duration stuckAfter,
                         @Value("${pulsevigil.webhooks.connect-timeout}") Duration connectTimeout,
                         @Value("${pulsevigil.webhooks.request-timeout}") Duration requestTimeout,
                         @Value("${pulsevigil.webhooks.allow-private-addresses}") boolean allowPrivate) {
        this(deliveries, webhooks, transactionManager, batchSize, stuckAfter,
                new WebhookHttpClient(connectTimeout, requestTimeout, allowPrivate));
    }

    WebhookSender(WebhookDeliveryRepository deliveries, WebhookRepository webhooks,
                  PlatformTransactionManager transactionManager, int batchSize, Duration stuckAfter,
                  WebhookHttpClient client) {
        this.deliveries = deliveries;
        this.webhooks = webhooks;
        this.transaction = new TransactionTemplate(transactionManager);
        this.batchSize = batchSize;
        this.stuckAfter = stuckAfter;
        this.client = client;
    }

    /** Sends one batch and waits for it. Returns how many deliveries were attempted. */
    public int sendPending(Instant now) {
        List<Long> ids = transaction.execute(status -> {
            int released = deliveries.releaseStuck(now.minus(stuckAfter), now);
            if (released > 0) {
                log.warn("{} webhook deliveries were stuck in SENDING, queued them again", released);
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
        // one virtual thread each, so a slow receiver doesn't hold up the rest. close() waits for all of them.
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Long id : ids) {
                executor.submit(() -> deliver(id));
            }
        }
        return ids.size();
    }

    void deliver(long id) {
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
        if (!webhook.get().isEnabled()) {
            finish(id, null, "Webhook is disabled");
            return;
        }
        Result result = send(webhook.get(), delivery);
        finish(id, result.status(), result.error());
        if (result.error() == null) {
            log.info("Sent {} for incident {} to webhook {} ({})", delivery.getEvent(), delivery.getIncidentId(),
                    webhook.get().getId(), webhook.get().getName());
        } else {
            // never the URL, it can have a token in it
            log.warn("Webhook {} ({}) failed for {} of incident {}: {}", webhook.get().getId(),
                    webhook.get().getName(), delivery.getEvent(), delivery.getIncidentId(), result.error());
        }
    }

    private Result send(Webhook webhook, WebhookDelivery delivery) {
        long timestamp = Instant.now().getEpochSecond();
        Map<String, String> headers = Map.of(
                EVENT_HEADER, delivery.getEvent(),
                DELIVERY_HEADER, String.valueOf(delivery.getId()),
                TIMESTAMP_HEADER, String.valueOf(timestamp),
                SIGNATURE_HEADER, WebhookSigner.sign(webhook.getSecret(), timestamp, delivery.getPayload()));
        try {
            int status = client.post(webhook.getUrl(), headers, delivery.getPayload());
            return status >= 200 && status < 300 ? new Result(status, null) : new Result(status, "HTTP " + status);
        } catch (IOException e) {
            return new Result(null, describe(e));
        } catch (RuntimeException e) {
            // e.g. a URL the client can't parse, should not get past validation
            return new Result(null, "Could not send: " + e.getClass().getSimpleName());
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

    private void finish(long id, Integer responseStatus, String error) {
        transaction.executeWithoutResult(status -> deliveries.findById(id).ifPresent(delivery -> {
            if (error == null) {
                delivery.markSent(responseStatus);
            } else {
                delivery.markFailed(responseStatus, error);
            }
        }));
    }

    @PreDestroy
    void close() throws IOException {
        client.close();
    }

    private record Result(Integer status, String error) {
    }
}
