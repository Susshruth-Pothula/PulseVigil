package io.github.susshruthpothula.pulsevigil.webhook;

import static io.github.susshruthpothula.pulsevigil.check.CheckStatus.DOWN;
import static io.github.susshruthpothula.pulsevigil.check.CheckStatus.UP;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.susshruthpothula.pulsevigil.check.CheckResult;
import io.github.susshruthpothula.pulsevigil.check.CheckResultRepository;
import io.github.susshruthpothula.pulsevigil.check.CheckStatus;
import io.github.susshruthpothula.pulsevigil.incident.Incident;
import io.github.susshruthpothula.pulsevigil.incident.IncidentRepository;
import io.github.susshruthpothula.pulsevigil.incident.IncidentService;
import io.github.susshruthpothula.pulsevigil.incident.IncidentService.Change;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

// Incidents opened, reopened and resolved by the real IncidentService queue deliveries in the same transaction.
@SpringBootTest(properties = "pulsevigil.regions=eu-test,us-test")
class WebhookAlertsTest {

    // far in the past, so a running backend's sender never picks these rows up (it only takes rows up to now)
    private static final Instant NOW = Instant.parse("2000-01-01T12:00:00Z");

    @Autowired
    private IncidentService incidentService;

    @Autowired
    private WebhookAlerts alerts;

    @Autowired
    private MonitorRepository monitors;

    @Autowired
    private IncidentRepository incidents;

    @Autowired
    private CheckResultRepository results;

    @Autowired
    private WebhookRepository webhooks;

    @Autowired
    private WebhookDeliveryRepository deliveries;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JsonMapper jsonMapper;

    private Monitor monitor;
    private final List<Webhook> created = new ArrayList<>();

    @BeforeEach
    void setUp() {
        monitor = monitors.save(new Monitor("Alerts test", MonitorType.HTTP, "https://example.com", 60, 5000, null,
                true));
    }

    @AfterEach
    void tearDown() {
        // incidents, results and deliveries go with the monitor and webhooks through ON DELETE CASCADE
        monitors.deleteById(monitor.getId());
        webhooks.deleteAll(created);
    }

    @Test
    void openedIncidentQueuesOneDeliveryPerEnabledWebhook() {
        Webhook first = webhook(true);
        Webhook second = webhook(true);
        Webhook disabled = webhook(false);
        allRegions(NOW, DOWN, "Connection refused");

        assertThat(incidentService.evaluate(monitor, NOW)).isEqualTo(Change.OPENED);

        List<WebhookDelivery> queued = deliveriesFor(first, second, disabled);
        assertThat(queued).extracting(WebhookDelivery::getWebhookId)
                .containsExactlyInAnyOrder(first.getId(), second.getId());
        assertThat(queued).allSatisfy(delivery -> {
            assertThat(delivery.getEvent()).isEqualTo("incident.opened");
            assertThat(delivery.getStatus()).isEqualTo(WebhookDelivery.Status.PENDING);
            assertThat(delivery.getAttempts()).isZero();
            assertThat(delivery.getCreatedAt()).isEqualTo(NOW);
        });

        JsonNode body = jsonMapper.readTree(queued.getFirst().getPayload());
        assertThat(body.get("event").asString()).isEqualTo("incident.opened");
        assertThat(body.get("occurredAt").asString()).isEqualTo("2000-01-01T12:00:00Z");
        assertThat(body.get("incident").get("id").asLong()).isEqualTo(queued.getFirst().getIncidentId());
        assertThat(body.get("incident").get("monitorName").asString()).isEqualTo("Alerts test");
        assertThat(body.get("incident").get("open").asBoolean()).isTrue();
        assertThat(body.get("incident").get("cause").asString()).isEqualTo("Connection refused");
        // nothing about the webhook itself goes into the body
        assertThat(queued.getFirst().getPayload()).doesNotContain(first.getSecret()).doesNotContain(first.getUrl());
    }

    @Test
    void resolveAndReopenQueueTheirOwnEvents() {
        Webhook webhook = webhook(true);
        allRegions(NOW, DOWN, "Connection refused");
        incidentService.evaluate(monitor, NOW);
        Instant up = NOW.plusSeconds(120);
        allRegions(up, UP, null);
        assertThat(incidentService.evaluate(monitor, up)).isEqualTo(Change.RESOLVED);
        // within the 5 minute flap cooldown
        Instant downAgain = up.plusSeconds(60);
        allRegions(downAgain, DOWN, "Timed out");
        assertThat(incidentService.evaluate(monitor, downAgain)).isEqualTo(Change.REOPENED);

        List<WebhookDelivery> queued = deliveriesFor(webhook);
        assertThat(queued).extracting(WebhookDelivery::getEvent)
                .containsExactly("incident.opened", "incident.resolved", "incident.reopened");
        assertThat(queued).extracting(WebhookDelivery::getIncidentId).containsOnly(queued.getFirst().getIncidentId());
        JsonNode resolved = jsonMapper.readTree(queued.get(1).getPayload());
        assertThat(resolved.get("incident").get("open").asBoolean()).isFalse();
        assertThat(resolved.get("incident").get("resolvedAt").asString()).isEqualTo("2000-01-01T12:02:00Z");
    }

    @Test
    void nothingChangedNothingQueued() {
        Webhook webhook = webhook(true);
        allRegions(NOW, UP, null);

        assertThat(incidentService.evaluate(monitor, NOW)).isEqualTo(Change.NONE);
        assertThat(deliveriesFor(webhook)).isEmpty();
    }

    @Test
    void rolledBackChangeQueuesNothing() {
        Webhook webhook = webhook(true);
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        transaction.executeWithoutResult(status -> {
            Incident incident = incidents.saveAndFlush(new Incident(monitor.getId(), NOW, 2, 2, "x"));
            alerts.incidentChanged(WebhookEvent.OPENED, incident, monitor, NOW);
            status.setRollbackOnly();
        });

        assertThat(deliveriesFor(webhook)).isEmpty();
        assertThat(incidents.findByMonitorIdAndResolvedAtIsNull(monitor.getId())).isEmpty();
    }

    @Test
    void refusedOutsideATransaction() {
        webhook(true);
        Incident incident = incidents.save(new Incident(monitor.getId(), NOW, 2, 2, "x"));

        assertThatThrownBy(() -> alerts.incidentChanged(WebhookEvent.OPENED, incident, monitor, NOW))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    private Webhook webhook(boolean enabled) {
        Webhook webhook = webhooks.save(new Webhook("Alerts test " + created.size(),
                "https://hooks.example.com/" + created.size(), "whsec_alerts" + created.size(), enabled, null));
        created.add(webhook);
        return webhook;
    }

    private List<WebhookDelivery> deliveriesFor(Webhook... targets) {
        List<WebhookDelivery> found = new ArrayList<>();
        for (Webhook target : targets) {
            found.addAll(deliveries.findByWebhookIdOrderByIdAsc(target.getId()));
        }
        return found;
    }

    private void allRegions(Instant now, CheckStatus status, String error) {
        for (String region : List.of("eu-test", "us-test")) {
            results.save(new CheckResult(monitor.getId(), region, now.minusSeconds(10), status,
                    status == UP ? 100 : 5000, status == UP ? 200 : null, error));
        }
    }
}
