package io.github.susshruthpothula.pulsevigil.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import io.github.susshruthpothula.pulsevigil.incident.Incident;
import io.github.susshruthpothula.pulsevigil.incident.IncidentRepository;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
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

    // the sender only takes rows created up to "now", so with a date this old it only sees this test's rows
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
    private PlatformTransactionManager transactionManager;

    private final List<Received> received = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private volatile int responseStatus = 200;
    private Monitor monitor;
    private Incident incident;
    private Webhook webhook;
    private WebhookSender sender;

    record Received(Headers headers, String body) {
    }

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/hook", exchange -> {
            received.add(new Received(exchange.getRequestHeaders(),
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            if (responseStatus == 302) {
                exchange.getResponseHeaders().add("Location", "http://127.0.0.1:1/elsewhere");
            }
            exchange.sendResponseHeaders(responseStatus, -1);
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
        WebhookDelivery delivery = queue(NOW, "{\"event\":\"incident.opened\"}");

        assertThat(sender.sendPending(NOW)).isEqualTo(1);

        WebhookDelivery saved = reload(delivery);
        assertThat(saved.getStatus()).isEqualTo(WebhookDelivery.Status.SENT);
        assertThat(saved.getAttempts()).isEqualTo(1);
        assertThat(saved.getResponseStatus()).isEqualTo(200);
        assertThat(saved.getError()).isNull();
        assertThat(saved.getLastAttemptAt()).isEqualTo(NOW);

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
        queue(NOW, "{}");

        sender.sendPending(NOW);
        assertThat(sender.sendPending(NOW.plusSeconds(2))).isZero();

        assertThat(received).hasSize(1);
    }

    @Test
    void non2xxIsAFailure() {
        responseStatus = 500;
        WebhookDelivery delivery = queue(NOW, "{}");

        sender.sendPending(NOW);

        WebhookDelivery saved = reload(delivery);
        assertThat(saved.getStatus()).isEqualTo(WebhookDelivery.Status.FAILED);
        assertThat(saved.getResponseStatus()).isEqualTo(500);
        assertThat(saved.getError()).isEqualTo("HTTP 500");
    }

    @Test
    void redirectIsAFailureAndNotFollowed() {
        responseStatus = 302;
        WebhookDelivery delivery = queue(NOW, "{}");

        sender.sendPending(NOW);

        assertThat(reload(delivery).getError()).isEqualTo("HTTP 302");
        assertThat(received).hasSize(1);
    }

    @Test
    void refusedConnectionIsAFailure() throws IOException {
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
            assertThat(saved.getStatus()).isEqualTo(WebhookDelivery.Status.FAILED);
            assertThat(saved.getResponseStatus()).isNull();
            assertThat(saved.getError()).isEqualTo("Connection refused");
        } finally {
            webhooks.delete(unreachable);
        }
    }

    @Test
    void privateAddressIsRefusedWithoutTheOptIn() throws IOException {
        sender.close();
        sender = sender(false);
        WebhookDelivery delivery = queue(NOW, "{}");

        sender.sendPending(NOW);

        WebhookDelivery saved = reload(delivery);
        assertThat(saved.getStatus()).isEqualTo(WebhookDelivery.Status.FAILED);
        assertThat(saved.getError()).contains("127.0.0.1").contains("may not be sent to");
        assertThat(received).isEmpty();
    }

    @Test
    void disabledWebhookIsNotCalled() {
        WebhookDelivery delivery = queue(NOW, "{}");
        webhooks.findById(webhook.getId()).ifPresent(found -> {
            found.update(found.getName(), found.getUrl(), false, null);
            webhooks.save(found);
        });

        sender.sendPending(NOW);

        assertThat(reload(delivery).getStatus()).isEqualTo(WebhookDelivery.Status.FAILED);
        assertThat(reload(delivery).getError()).isEqualTo("Webhook is disabled");
        assertThat(received).isEmpty();
    }

    @Test
    void deliveryStuckInSendingIsSentAgain() {
        WebhookDelivery delivery = queue(NOW.minus(Duration.ofMinutes(10)), "{}");
        deliveries.markSending(List.of(delivery.getId()), NOW.minus(Duration.ofMinutes(6)));

        sender.sendPending(NOW);

        WebhookDelivery saved = reload(delivery);
        assertThat(saved.getStatus()).isEqualTo(WebhookDelivery.Status.SENT);
        assertThat(saved.getAttempts()).isEqualTo(2);
        assertThat(received).hasSize(1);
    }

    @Test
    void deliveryBeingSentRightNowIsLeftAlone() {
        WebhookDelivery delivery = queue(NOW.minus(Duration.ofMinutes(2)), "{}");
        deliveries.markSending(List.of(delivery.getId()), NOW.minus(Duration.ofMinutes(1)));

        assertThat(sender.sendPending(NOW)).isZero();

        assertThat(reload(delivery).getStatus()).isEqualTo(WebhookDelivery.Status.SENDING);
        assertThat(received).isEmpty();
    }

    @Test
    void oldestFirstAndOnlyUpToNow() {
        WebhookDelivery later = queue(NOW.plusSeconds(60), "{\"n\":2}");
        WebhookDelivery first = queue(NOW, "{\"n\":1}");

        sender.sendPending(NOW);

        assertThat(reload(first).getStatus()).isEqualTo(WebhookDelivery.Status.SENT);
        assertThat(reload(later).getStatus()).isEqualTo(WebhookDelivery.Status.PENDING);
    }

    private WebhookSender sender(boolean allowPrivate) {
        WebhookHttpClient client = new WebhookHttpClient(new GuardedDnsResolver(allowPrivate),
                SSLContexts.createSystemDefault(), Duration.ofSeconds(2), Duration.ofSeconds(3));
        return new WebhookSender(deliveries, webhooks, transactionManager, 20, Duration.ofMinutes(5), client);
    }

    private WebhookDelivery queue(Instant createdAt, String payload) {
        return deliveries.save(new WebhookDelivery(webhook.getId(), incident.getId(), WebhookEvent.OPENED, payload,
                createdAt));
    }

    private WebhookDelivery reload(WebhookDelivery delivery) {
        return deliveries.findById(delivery.getId()).orElseThrow();
    }
}
