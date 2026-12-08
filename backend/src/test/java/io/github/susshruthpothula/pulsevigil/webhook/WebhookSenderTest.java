package io.github.susshruthpothula.pulsevigil.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import io.github.susshruthpothula.pulsevigil.incident.Incident;
import io.github.susshruthpothula.pulsevigil.incident.IncidentRepository;
import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindow;
import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindowRepository;
import io.github.susshruthpothula.pulsevigil.metrics.PulsevigilMetrics;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.hc.core5.ssl.SSLContexts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;

// Sends real requests to a local HTTP server and checks what's saved for each delivery.
@SpringBootTest
class WebhookSenderTest {

    // the sender only takes rows due by "now", so with a date this old it only sees this test's rows
    private static final Instant NOW = Instant.parse("2000-01-01T12:00:00Z");

    @Autowired
    private MonitorRepository monitors;

    @Autowired
    private IncidentRepository incidents;

    @Autowired
    private WebhookRepository webhooks;

    @Autowired
    private WebhookDeliveryRepository deliveries;

    @Autowired
    private MaintenanceWindowRepository maintenance;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final List<Received> received = new CopyOnWriteArrayList<>();
    // the server answers with these in order, then 200
    private final Queue<Reply> replies = new ConcurrentLinkedQueue<>();
    private volatile String slowBody;
    private HttpServer server;
    private Monitor monitor;
    private Incident incident;
    private Webhook webhook;
    private WebhookSender sender;
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    record Received(Headers headers, String body) {
    }

    record Reply(int status, String retryAfter) {
    }

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/hook", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            // a slow request is only counted once it's done, like a receiver that processes in order of finishing
            if (body.equals(slowBody)) {
                try {
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            received.add(new Received(exchange.getRequestHeaders(), body));
            Reply reply = replies.poll();
            int status = reply != null ? reply.status() : 200;
            if (status == 302) {
                exchange.getResponseHeaders().add("Location", "http://127.0.0.1:1/elsewhere");
            }
            if (reply != null && reply.retryAfter() != null) {
                exchange.getResponseHeaders().add("Retry-After", reply.retryAfter());
            }
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.start();

        monitor = monitors.save(new Monitor("Sender test", MonitorType.HTTP, "https://example.com", 60, 5000, null,
                true));
        incident = incidents.saveAndFlush(new Incident(monitor.getId(), NOW.minusSeconds(60), 2, 2, "x"));
        webhook = webhooks.save(new Webhook("Sender test", "http://127.0.0.1:" + server.getAddress().getPort()
                + "/hook", "whsec_sender_test", true, null));
        sender = sender(true);
    }

    @AfterEach
    void tearDown() throws IOException {
        server.stop(0);
        sender.close();
        monitors.deleteById(monitor.getId());
        webhooks.deleteById(webhook.getId());
    }

    @Test
    void sendsASignedRequestAndMarksItSent() {
        WebhookDelivery delivery = queue(NOW, WebhookEvent.OPENED, "{\"event\":\"incident.opened\"}");

        assertThat(sender.sendPending(NOW)).isEqualTo(1);

        WebhookDelivery saved = reload(delivery);
        assertThat(saved.getStatus()).isEqualTo(WebhookDelivery.Status.SENT);
        assertThat(saved.getAttempts()).isEqualTo(1);
        assertThat(saved.getResponseStatus()).isEqualTo(200);
        assertThat(attempts("sent")).isEqualTo(1);
        assertThat(meters.get("pulsevigil.webhook.delivery").timer().count()).isEqualTo(1);
        assertThat(saved.getError()).isNull();
        assertThat(saved.getLastAttemptAt()).isEqualTo(NOW);
        assertThat(saved.getNextAttemptAt()).isNull();

        Received request = received.getFirst();
        assertThat(request.body()).isEqualTo("{\"event\":\"incident.opened\"}");
        assertThat(request.headers().getFirst(WebhookSender.EVENT_HEADER)).isEqualTo("incident.opened");
        assertThat(request.headers().getFirst(WebhookSender.DELIVERY_HEADER))
                .isEqualTo(String.valueOf(delivery.getId()));
        long timestamp = Long.parseLong(request.headers().getFirst(WebhookSender.TIMESTAMP_HEADER));
        assertThat(request.headers().getFirst(WebhookSender.SIGNATURE_HEADER))
                .isEqualTo(WebhookSigner.sign("whsec_sender_test", timestamp, request.body()));
        // the secret itself never goes over the wire
        assertThat(request.headers().values().toString()).doesNotContain("whsec_sender_test");
    }

    @Test
    void sentDeliveriesAreNotSentAgain() {
        queue(NOW, WebhookEvent.OPENED, "{}");

        sender.sendPending(NOW);
        assertThat(sender.sendPending(NOW.plusSeconds(2))).isZero();

        assertThat(received).hasSize(1);
    }

    @Test
    void serverErrorIsRetriedAfterTheBackoff() {
        replies.add(new Reply(500, null));
        WebhookDelivery delivery = queue(NOW, WebhookEvent.OPENED, "{}");

        sender.sendPending(NOW);

        WebhookDelivery waiting = reload(delivery);
        assertThat(waiting.getStatus()).isEqualTo(WebhookDelivery.Status.PENDING);
        assertThat(waiting.getAttempts()).isEqualTo(1);
        assertThat(waiting.getResponseStatus()).isEqualTo(500);
        assertThat(waiting.getError()).isEqualTo("HTTP 500");
        assertThat(waiting.getNextAttemptAt()).isEqualTo(NOW.plusSeconds(30));
        assertThat(attempts("retry")).isEqualTo(1);
        assertThat(attempts("failed")).isZero();

        // not due yet
        assertThat(sender.sendPending(NOW.plusSeconds(29))).isZero();

        assertThat(sender.sendPending(NOW.plusSeconds(30))).isEqualTo(1);
        WebhookDelivery sent = reload(delivery);
        assertThat(sent.getStatus()).isEqualTo(WebhookDelivery.Status.SENT);
        assertThat(sent.getAttempts()).isEqualTo(2);
        assertThat(sent.getError()).isNull();
        assertThat(received).hasSize(2);
        // same delivery id both times, so the receiver can drop a duplicate
        assertThat(received).extracting(request -> request.headers().getFirst(WebhookSender.DELIVERY_HEADER))
                .containsOnly(String.valueOf(delivery.getId()));
    }

    @Test
    void givesUpAfterTheLastAttempt() {
        for (int i = 0; i < 10; i++) {
            replies.add(new Reply(503, null));
        }
        WebhookDelivery delivery = queue(NOW, WebhookEvent.OPENED, "{}");

        Instant at = NOW;
        for (int attempt = 1; attempt <= 6; attempt++) {
            assertThat(sender.sendPending(at)).as("attempt %d", attempt).isEqualTo(1);
            WebhookDelivery saved = reload(delivery);
            at = saved.getNextAttemptAt() != null ? saved.getNextAttemptAt() : at;
        }

        WebhookDelivery failed = reload(delivery);
        assertThat(failed.getStatus()).isEqualTo(WebhookDelivery.Status.FAILED);
        assertThat(failed.getAttempts()).isEqualTo(6);
        assertThat(failed.getError()).isEqualTo("HTTP 503 (gave up after 6 attempts)");
        assertThat(failed.getNextAttemptAt()).isNull();
        // about 30s + 2m + 8m + 32m + 1h after the first attempt
        assertThat(failed.getLastAttemptAt()).isEqualTo(NOW.plus(Duration.ofMinutes(102).plusSeconds(30)));
        assertThat(sender.sendPending(at.plus(Duration.ofDays(1)))).isZero();
        assertThat(received).hasSize(6);
    }

    @Test
    void clientErrorsAndRedirectsAreNotRetried() {
        replies.add(new Reply(404, null));
        replies.add(new Reply(302, null));
        WebhookDelivery notFound = queue(NOW, WebhookEvent.OPENED, "{}");

        sender.sendPending(NOW);
        Incident other = resolvedIncident(NOW.minusSeconds(30), NOW.minusSeconds(20));
        WebhookDelivery redirected = deliveries.save(new WebhookDelivery(webhook.getId(), other.getId(),
                WebhookEvent.RESOLVED, "{}", NOW));
        sender.sendPending(NOW);

        assertThat(reload(notFound).getStatus()).isEqualTo(WebhookDelivery.Status.FAILED);
        assertThat(reload(notFound).getError()).isEqualTo("HTTP 404");
        assertThat(reload(notFound).getNextAttemptAt()).isNull();
        assertThat(reload(redirected).getStatus()).isEqualTo(WebhookDelivery.Status.FAILED);
        assertThat(reload(redirected).getError()).isEqualTo("HTTP 302");
        assertThat(attempts("failed")).isEqualTo(2);
        assertThat(attempts("retry")).isZero();
        assertThat(received).hasSize(2);
    }

    @Test
    void retryAfterFromTheReceiverIsUsed() {
        replies.add(new Reply(429, "120"));
        WebhookDelivery delivery = queue(NOW, WebhookEvent.OPENED, "{}");

        sender.sendPending(NOW);

        assertThat(reload(delivery).getNextAttemptAt()).isEqualTo(NOW.plusSeconds(120));
        assertThat(reload(delivery).getError()).isEqualTo("HTTP 429");
    }

    // on a 500 a Retry-After isn't promised to mean anything, so our own backoff is used
    @Test
    void retryAfterOnOtherStatusesIsIgnored() {
        replies.add(new Reply(500, "600"));
        WebhookDelivery delivery = queue(NOW, WebhookEvent.OPENED, "{}");

        sender.sendPending(NOW);

        assertThat(reload(delivery).getNextAttemptAt()).isEqualTo(NOW.plusSeconds(30));
    }

    @Test
    void refusedConnectionIsRetried() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closedPort = socket.getLocalPort();
        }
        Webhook unreachable = webhooks.save(new Webhook("Unreachable", "http://127.0.0.1:" + closedPort + "/hook",
                "whsec_u", true, null));
        try {
            WebhookDelivery delivery = deliveries.save(new WebhookDelivery(unreachable.getId(), incident.getId(),
                    WebhookEvent.OPENED, "{}", NOW));

            sender.sendPending(NOW);

            WebhookDelivery saved = reload(delivery);
            assertThat(saved.getStatus()).isEqualTo(WebhookDelivery.Status.PENDING);
            assertThat(saved.getResponseStatus()).isNull();
            assertThat(saved.getError()).isEqualTo("Connection refused");
            assertThat(saved.getNextAttemptAt()).isEqualTo(NOW.plusSeconds(30));
        } finally {
            webhooks.delete(unreachable);
        }
    }

    @Test
    void blockedAddressIsNotRetried() throws IOException {
        sender.close();
        sender = sender(false);
        WebhookDelivery delivery = queue(NOW, WebhookEvent.OPENED, "{}");

        sender.sendPending(NOW);

        WebhookDelivery saved = reload(delivery);
        assertThat(saved.getStatus()).isEqualTo(WebhookDelivery.Status.FAILED);
        assertThat(saved.getError()).contains("127.0.0.1").contains("may not be sent to");
        assertThat(received).isEmpty();
    }

    @Test
    void disabledWebhookIsNotCalled() {
        WebhookDelivery delivery = queue(NOW, WebhookEvent.OPENED, "{}");
        webhooks.findById(webhook.getId()).ifPresent(found -> {
            found.update(found.getName(), found.getUrl(), false, null);
            webhooks.save(found);
        });

        sender.sendPending(NOW);

        assertThat(reload(delivery).getStatus()).isEqualTo(WebhookDelivery.Status.FAILED);
        assertThat(reload(delivery).getError()).isEqualTo("Webhook is disabled");
        assertThat(received).isEmpty();
        assertThat(attempts("failed")).isEqualTo(1);
        assertThat(meters.find("pulsevigil.webhook.delivery").timer()).isNull();
    }

    // "opened" kept failing and "resolved" got through meanwhile. Sending "opened" now would make it look down
    // again, and the receiver already has the newer state.
    @Test
    void olderAlertIsDroppedOnceANewerOneWasSent() {
        replies.add(new Reply(500, null));
        WebhookDelivery opened = queue(NOW, WebhookEvent.OPENED, body("opened"));
        sender.sendPending(NOW);
        WebhookDelivery resolved = queue(NOW.plusSeconds(10), WebhookEvent.RESOLVED, body("resolved"));
        sender.sendPending(NOW.plusSeconds(10));

        sender.sendPending(NOW.plusSeconds(30));

        assertThat(reload(resolved).getStatus()).isEqualTo(WebhookDelivery.Status.SENT);
        assertThat(reload(opened).getStatus()).isEqualTo(WebhookDelivery.Status.FAILED);
        assertThat(reload(opened).getError())
                .isEqualTo("Superseded by a newer alert for this incident that was already sent");
        assertThat(received).extracting(Received::body).containsExactly(body("opened"), body("resolved"));
        assertThat(attempts("retry")).isEqualTo(1);
        assertThat(attempts("sent")).isEqualTo(1);
        assertThat(attempts("failed")).isZero();
    }

    // "resolved" was refused for good, so the receiver has nothing newer. "opened" is still worth getting through.
    @Test
    void olderAlertKeepsRetryingWhenTheNewerOneFailed() {
        replies.add(new Reply(500, null));
        replies.add(new Reply(410, null));
        WebhookDelivery opened = queue(NOW, WebhookEvent.OPENED, body("opened"));
        sender.sendPending(NOW);
        WebhookDelivery resolved = queue(NOW.plusSeconds(10), WebhookEvent.RESOLVED, body("resolved"));
        sender.sendPending(NOW.plusSeconds(10));
        assertThat(reload(resolved).getStatus()).isEqualTo(WebhookDelivery.Status.FAILED);

        sender.sendPending(NOW.plusSeconds(30));

        assertThat(reload(opened).getStatus()).isEqualTo(WebhookDelivery.Status.SENT);
        assertThat(received).extracting(Received::body)
                .containsExactly(body("opened"), body("resolved"), body("opened"));
    }

    // both failing: a newer one that's only waiting doesn't stop the older one, and they still arrive in order
    @Test
    void olderAlertIsNotDroppedForANewerOneThatIsStillWaiting() {
        replies.add(new Reply(500, null));
        replies.add(new Reply(500, null));
        WebhookDelivery opened = queue(NOW, WebhookEvent.OPENED, body("opened"));
        sender.sendPending(NOW);
        WebhookDelivery resolved = queue(NOW.plusSeconds(20), WebhookEvent.RESOLVED, body("resolved"));
        sender.sendPending(NOW.plusSeconds(20));
        assertThat(reload(resolved).getNextAttemptAt()).isEqualTo(NOW.plusSeconds(50));

        sender.sendPending(NOW.plusSeconds(30));
        sender.sendPending(NOW.plusSeconds(50));

        assertThat(reload(opened).getStatus()).isEqualTo(WebhookDelivery.Status.SENT);
        assertThat(reload(resolved).getStatus()).isEqualTo(WebhookDelivery.Status.SENT);
        assertThat(received).extracting(Received::body)
                .containsExactly(body("opened"), body("resolved"), body("opened"), body("resolved"));
    }

    // "opened" and "resolved" are both waiting when "reopened" gets through: neither is worth sending any more
    @Test
    void aSentAlertDropsEveryOlderOneStillWaiting() {
        replies.add(new Reply(500, null));
        replies.add(new Reply(500, null));
        WebhookDelivery opened = queue(NOW, WebhookEvent.OPENED, body("opened"));
        sender.sendPending(NOW);
        WebhookDelivery resolved = queue(NOW.plusSeconds(5), WebhookEvent.RESOLVED, body("resolved"));
        sender.sendPending(NOW.plusSeconds(5));
        WebhookDelivery reopened = queue(NOW.plusSeconds(10), WebhookEvent.REOPENED, body("reopened"));
        sender.sendPending(NOW.plusSeconds(10));

        sender.sendPending(NOW.plusSeconds(35));

        assertThat(reload(reopened).getStatus()).isEqualTo(WebhookDelivery.Status.SENT);
        assertThat(reload(opened).getError()).startsWith("Superseded");
        assertThat(reload(resolved).getError()).startsWith("Superseded");
        assertThat(received).extracting(Received::body)
                .containsExactly(body("opened"), body("resolved"), body("reopened"));
    }

    // a reminder that was dropped (never sent) is not a newer state the receiver has
    @Test
    void aDroppedNewerAlertDoesNotSupersede() {
        replies.add(new Reply(500, null));
        WebhookDelivery opened = queue(NOW, WebhookEvent.OPENED, body("opened"));
        sender.sendPending(NOW);
        WebhookDelivery dropped = queue(NOW.plusSeconds(5), WebhookEvent.REMINDER, body("reminder"));
        dropped.markFailed(null, "Reminder no longer needed, the incident was acknowledged or resolved");
        deliveries.save(dropped);

        sender.sendPending(NOW.plusSeconds(30));

        assertThat(reload(opened).getStatus()).isEqualTo(WebhookDelivery.Status.SENT);
    }

    // Due in the same batch: the older one goes first and the newer one only after it finished, even when the
    // older one is slow. Sent side by side, "resolved" would arrive first here.
    @Test
    void alertsForTheSameIncidentInOneBatchGoInOrder() {
        slowBody = body("opened");
        queue(NOW, WebhookEvent.OPENED, body("opened"));
        queue(NOW, WebhookEvent.RESOLVED, body("resolved"));

        assertThat(sender.sendPending(NOW)).isEqualTo(2);

        assertThat(received).extracting(Received::body).containsExactly(body("opened"), body("resolved"));
    }

    // an older alert still on its way holds the newer one back until it's done
    @Test
    void newerAlertWaitsWhileAnOlderOneIsBeingSent() {
        WebhookDelivery older = queue(NOW.minusSeconds(30), WebhookEvent.OPENED, body("opened"));
        deliveries.markSending(List.of(older.getId()), NOW.minusSeconds(5));
        WebhookDelivery newer = queue(NOW, WebhookEvent.RESOLVED, body("resolved"));

        assertThat(sender.sendPending(NOW)).isZero();
        assertThat(reload(newer).getStatus()).isEqualTo(WebhookDelivery.Status.PENDING);

        WebhookDelivery done = reload(older);
        done.markSent(200);
        deliveries.save(done);

        assertThat(sender.sendPending(NOW)).isEqualTo(1);
        assertThat(reload(newer).getStatus()).isEqualTo(WebhookDelivery.Status.SENT);
    }

    @Test
    void reminderRetryIsDroppedAfterAcknowledging() {
        replies.add(new Reply(500, null));
        WebhookDelivery reminder = queue(NOW, WebhookEvent.REMINDER, "{}");
        sender.sendPending(NOW);
        Incident current = incidents.findById(incident.getId()).orElseThrow();
        current.acknowledge("admin", NOW.plusSeconds(5));
        incidents.saveAndFlush(current);

        sender.sendPending(NOW.plusSeconds(30));

        assertThat(reload(reminder).getStatus()).isEqualTo(WebhookDelivery.Status.FAILED);
        assertThat(reload(reminder).getError()).startsWith("Reminder no longer needed");
        assertThat(received).hasSize(1);
    }

    @Test
    void reminderForAResolvedIncidentIsNotSent() {
        WebhookDelivery reminder = queue(NOW, WebhookEvent.REMINDER, "{}");
        Incident current = incidents.findById(incident.getId()).orElseThrow();
        current.resolve(NOW.minusSeconds(5));
        incidents.saveAndFlush(current);

        sender.sendPending(NOW);

        assertThat(reload(reminder).getStatus()).isEqualTo(WebhookDelivery.Status.FAILED);
        assertThat(received).isEmpty();
    }

    // queued before the window started, sent after: checked again right before sending
    @Test
    void reminderIsNotSentOnceMaintenanceHasStarted() {
        WebhookDelivery reminder = queue(NOW.minusSeconds(30), WebhookEvent.REMINDER, "{}");
        Long window = maintenance.saveAndFlush(new MaintenanceWindow("Upgrade", NOW.minusSeconds(10),
                NOW.plusSeconds(600), List.of(monitor.getId()), "admin")).getId();
        try {
            sender.sendPending(NOW);
        } finally {
            maintenance.deleteById(window);
        }

        assertThat(reload(reminder).getStatus()).isEqualTo(WebhookDelivery.Status.FAILED);
        assertThat(reload(reminder).getError()).isEqualTo("Reminder not sent, the monitor is under maintenance");
        assertThat(received).isEmpty();
    }

    // only reminders are held back: a resolved alert is good news, and an opened one was a real outage before
    @Test
    void otherAlertsAreStillSentDuringMaintenance() {
        WebhookDelivery resolved = queue(NOW.minusSeconds(30), WebhookEvent.RESOLVED, body("resolved"));
        Long window = maintenance.saveAndFlush(new MaintenanceWindow("Upgrade", NOW.minusSeconds(10),
                NOW.plusSeconds(600), List.of(monitor.getId()), "admin")).getId();
        try {
            sender.sendPending(NOW);
        } finally {
            maintenance.deleteById(window);
        }

        assertThat(reload(resolved).getStatus()).isEqualTo(WebhookDelivery.Status.SENT);
        assertThat(received).hasSize(1);
    }

    @Test
    void deliveryStuckInSendingIsSentAgain() {
        WebhookDelivery delivery = queue(NOW.minus(Duration.ofMinutes(10)), WebhookEvent.OPENED, "{}");
        deliveries.markSending(List.of(delivery.getId()), NOW.minus(Duration.ofMinutes(6)));

        sender.sendPending(NOW);

        WebhookDelivery saved = reload(delivery);
        assertThat(saved.getStatus()).isEqualTo(WebhookDelivery.Status.SENT);
        assertThat(saved.getAttempts()).isEqualTo(2);
        assertThat(received).hasSize(1);
    }

    @Test
    void stuckDeliveryWithoutAttemptsLeftIsGivenUp() {
        WebhookDelivery delivery = queue(NOW.minus(Duration.ofHours(3)), WebhookEvent.OPENED, "{}");
        for (int i = 0; i < 6; i++) {
            deliveries.markSending(List.of(delivery.getId()), NOW.minus(Duration.ofMinutes(6)));
        }

        assertThat(sender.sendPending(NOW)).isZero();

        WebhookDelivery saved = reload(delivery);
        assertThat(saved.getStatus()).isEqualTo(WebhookDelivery.Status.FAILED);
        assertThat(saved.getError()).isEqualTo("Stopped while sending and no attempts left");
        assertThat(received).isEmpty();
    }

    @Test
    void deliveryBeingSentRightNowIsLeftAlone() {
        WebhookDelivery delivery = queue(NOW.minus(Duration.ofMinutes(2)), WebhookEvent.OPENED, "{}");
        deliveries.markSending(List.of(delivery.getId()), NOW.minus(Duration.ofMinutes(1)));

        assertThat(sender.sendPending(NOW)).isZero();

        assertThat(reload(delivery).getStatus()).isEqualTo(WebhookDelivery.Status.SENDING);
        assertThat(received).isEmpty();
    }

    // by when they're due, not by id: a retry that's due earlier goes before a newer row
    @Test
    void dueDeliveriesGoEarliestFirst() throws IOException {
        Incident second = resolvedIncident(NOW.minusSeconds(50), NOW.minusSeconds(40));
        WebhookDelivery dueLater = deliveries.save(new WebhookDelivery(webhook.getId(), second.getId(),
                WebhookEvent.RESOLVED, "{\"n\":2}", NOW.minusSeconds(5)));
        WebhookDelivery dueEarlier = queue(NOW.minusSeconds(20), WebhookEvent.OPENED, "{\"n\":1}");
        assertThat(dueEarlier.getId()).isGreaterThan(dueLater.getId());
        sender.close();
        // one at a time, so the order of the requests shows the order they were taken in
        sender = new WebhookSender(deliveries, webhooks, incidents, maintenance, transactionManager, 1,
                Duration.ofMinutes(5), client(true), policy(), new PulsevigilMetrics(meters));

        sender.sendPending(NOW);
        sender.sendPending(NOW);

        assertThat(received).extracting(Received::body).containsExactly("{\"n\":1}", "{\"n\":2}");
    }

    private double attempts(String outcome) {
        var counter = meters.find("pulsevigil.webhook.deliveries").tag("outcome", outcome).counter();
        return counter == null ? 0 : counter.count();
    }

    private WebhookSender sender(boolean allowPrivate) {
        return new WebhookSender(deliveries, webhooks, incidents, maintenance, transactionManager, 20,
                Duration.ofMinutes(5), client(allowPrivate), policy(), new PulsevigilMetrics(meters));
    }

    private static WebhookHttpClient client(boolean allowPrivate) {
        return new WebhookHttpClient(new GuardedDnsResolver(allowPrivate), SSLContexts.createSystemDefault(),
                Duration.ofSeconds(2), Duration.ofSeconds(3));
    }

    // the real defaults, without jitter so the times are exact
    private static WebhookRetryPolicy policy() {
        return new WebhookRetryPolicy(6, Duration.ofSeconds(30), 4, Duration.ofHours(1), () -> 0.5);
    }

    // a monitor can only have one open incident, so extra ones are saved already resolved
    private Incident resolvedIncident(Instant startedAt, Instant resolvedAt) {
        Incident extra = new Incident(monitor.getId(), startedAt, 2, 2, "y");
        extra.resolve(resolvedAt);
        return incidents.saveAndFlush(extra);
    }

    private static String body(String event) {
        return "{\"event\":\"incident." + event + "\"}";
    }

    private WebhookDelivery queue(Instant createdAt, WebhookEvent event, String payload) {
        return deliveries.save(new WebhookDelivery(webhook.getId(), incident.getId(), event, payload, createdAt));
    }

    private WebhookDelivery reload(WebhookDelivery delivery) {
        return deliveries.findById(delivery.getId()).orElseThrow();
    }
}
