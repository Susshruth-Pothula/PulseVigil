package io.github.susshruthpothula.pulsevigil.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.susshruthpothula.pulsevigil.incident.Incident;
import io.github.susshruthpothula.pulsevigil.incident.IncidentRepository;
import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindow;
import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindowRepository;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * The reminder rule: an open, unacknowledged incident gets a reminder once {@code reminder_minutes} have passed
 * since the newer of (opened/reopened, newest delivery to that webhook), and never while one is still waiting.
 */
@SpringBootTest
class WebhookReminderTest {

    // far in the past, so incidents in a local dev database are never due here
    private static final Instant NOW = Instant.parse("2000-01-01T12:00:00Z");
    private static final int EVERY_30 = 30;

    @Autowired
    private WebhookAlerts alerts;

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

    private Monitor monitor;
    private Webhook webhook;
    private final List<Webhook> extraWebhooks = new ArrayList<>();
    private final List<Long> windows = new ArrayList<>();
    private Monitor otherMonitor;

    @BeforeEach
    void setUp() {
        monitor = monitors.save(new Monitor("Reminder test", MonitorType.HTTP, "https://example.com", 60, 5000, null,
                true));
        webhook = webhooks.save(new Webhook("Reminder test", "https://hooks.example.com/r", "whsec_r", true,
                EVERY_30));
    }

    @AfterEach
    void tearDown() {
        maintenance.deleteAllById(windows);
        if (otherMonitor != null) {
            monitors.deleteById(otherMonitor.getId());
        }
        monitors.deleteById(monitor.getId());
        webhooks.delete(webhook);
        webhooks.deleteAll(extraWebhooks);
    }

    @Test
    void dueOnceTheIntervalHasPassedSinceOpening() {
        Incident incident = openIncident(minutesAgo(30));

        alerts.queueDueReminders(NOW);

        assertThat(reminders()).singleElement().satisfies(reminder -> {
            assertThat(reminder.getIncidentId()).isEqualTo(incident.getId());
            assertThat(reminder.getStatus()).isEqualTo(WebhookDelivery.Status.PENDING);
            assertThat(reminder.getCreatedAt()).isEqualTo(NOW);
            assertThat(reminder.getPayload()).contains("\"event\":\"incident.reminder\"");
        });
    }

    @Test
    void notBeforeTheInterval() {
        openIncident(minutesAgo(29));

        alerts.queueDueReminders(NOW);

        assertThat(reminders()).isEmpty();
    }

    @Test
    void runningAgainRightAwayAddsNothing() {
        openIncident(minutesAgo(45));

        alerts.queueDueReminders(NOW);
        alerts.queueDueReminders(NOW);
        alerts.queueDueReminders(NOW.plusSeconds(60));

        assertThat(reminders()).hasSize(1);
    }

    @Test
    void theNextReminderWaitsAFullIntervalAfterTheLastOne() {
        openIncident(minutesAgo(45));
        alerts.queueDueReminders(NOW);
        markAll(WebhookDelivery.Status.SENT);

        alerts.queueDueReminders(NOW.plus(Duration.ofMinutes(29)));
        assertThat(reminders()).hasSize(1);

        alerts.queueDueReminders(NOW.plus(Duration.ofMinutes(30)));
        assertThat(reminders()).hasSize(2);
    }

    // a receiver that's down must not get a new delivery every minute
    @Test
    void aFailedReminderAlsoWaitsAFullInterval() {
        Incident incident = openIncident(minutesAgo(90));
        WebhookDelivery failed = new WebhookDelivery(webhook.getId(), incident.getId(), WebhookEvent.REMINDER, "{}",
                minutesAgo(10));
        failed.markFailed(503, "HTTP 503");
        deliveries.save(failed);

        alerts.queueDueReminders(NOW);
        assertThat(reminders()).hasSize(1);

        alerts.queueDueReminders(NOW.plus(Duration.ofMinutes(20)));
        assertThat(reminders()).hasSize(2);
    }

    @Test
    void nothingWhileADeliveryIsStillWaiting() {
        Incident incident = openIncident(minutesAgo(90));
        // an old alert that hasn't gone out yet, e.g. the receiver is slow
        deliveries.save(new WebhookDelivery(webhook.getId(), incident.getId(), WebhookEvent.OPENED, "{}",
                minutesAgo(90)));

        alerts.queueDueReminders(NOW);

        assertThat(reminders()).isEmpty();
    }

    @Test
    void theOpenedAlertCountsAsTheLastAlert() {
        Incident incident = openIncident(minutesAgo(90));
        WebhookDelivery opened = new WebhookDelivery(webhook.getId(), incident.getId(), WebhookEvent.OPENED, "{}",
                minutesAgo(20));
        opened.markSent(200);
        deliveries.save(opened);

        alerts.queueDueReminders(NOW);
        assertThat(reminders()).isEmpty();

        alerts.queueDueReminders(NOW.plus(Duration.ofMinutes(10)));
        assertThat(reminders()).hasSize(1);
    }

    @Test
    void acknowledgingStopsReminders() {
        Incident incident = openIncident(minutesAgo(90));
        incident.acknowledge("admin", minutesAgo(5));
        incidents.saveAndFlush(incident);

        alerts.queueDueReminders(NOW);

        assertThat(reminders()).isEmpty();
    }

    @Test
    void resolvedIncidentsGetNoReminders() {
        Incident incident = openIncident(minutesAgo(90));
        incident.resolve(minutesAgo(1));
        incidents.saveAndFlush(incident);

        alerts.queueDueReminders(NOW);

        assertThat(reminders()).isEmpty();
    }

    @Test
    void reopeningRestartsTheTimer() {
        Incident incident = new Incident(monitor.getId(), minutesAgo(120), 2, 2, "x");
        incident.resolve(minutesAgo(15));
        incident.reopen(minutesAgo(10), 2, 2, "x");
        incidents.saveAndFlush(incident);

        alerts.queueDueReminders(NOW);
        assertThat(reminders()).isEmpty();

        alerts.queueDueReminders(NOW.plus(Duration.ofMinutes(20)));
        assertThat(reminders()).hasSize(1);
    }

    @Test
    void webhooksWithoutRemindersOrDisabledGetNone() {
        Webhook noReminders = extra(new Webhook("No reminders", "https://hooks.example.com/n", "whsec_n", true, null));
        Webhook disabled = extra(new Webhook("Disabled", "https://hooks.example.com/d", "whsec_d", false, EVERY_30));
        openIncident(minutesAgo(90));

        alerts.queueDueReminders(NOW);

        assertThat(deliveries.findByWebhookIdOrderByIdAsc(noReminders.getId())).isEmpty();
        assertThat(deliveries.findByWebhookIdOrderByIdAsc(disabled.getId())).isEmpty();
        assertThat(reminders()).hasSize(1);
    }

    // two instances running the job at the same moment still add one reminder
    @Test
    void concurrentRunsAddOneReminder() throws Exception {
        openIncident(minutesAgo(90));
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> runs = new ArrayList<>();

        try (ExecutorService executor = Executors.newFixedThreadPool(4)) {
            for (int i = 0; i < 4; i++) {
                runs.add(executor.submit(() -> {
                    start.await();
                    return alerts.queueDueReminders(NOW);
                }));
            }
            start.countDown();
            int total = 0;
            for (Future<Integer> run : runs) {
                total += run.get();
            }
            assertThat(total).isEqualTo(1);
        }
        assertThat(reminders()).hasSize(1);
    }

    @Test
    void noRemindersWhileTheMonitorIsUnderMaintenance() {
        openIncident(minutesAgo(45));
        Instant windowEnd = NOW.plus(Duration.ofMinutes(10));
        window(monitor, NOW, windowEnd);

        alerts.queueDueReminders(NOW);
        alerts.queueDueReminders(windowEnd.minusSeconds(1));
        assertThat(reminders()).isEmpty();

        // due again from the moment the window ends
        alerts.queueDueReminders(windowEnd);
        assertThat(reminders()).hasSize(1);
    }

    @Test
    void maintenanceOfAnotherMonitorDoesntStopReminders() {
        openIncident(minutesAgo(45));
        otherMonitor = monitors.save(new Monitor("Reminder test other", MonitorType.HTTP, "https://example.org", 60,
                5000, null, true));
        window(otherMonitor, NOW.minusSeconds(60), NOW.plusSeconds(600));

        alerts.queueDueReminders(NOW);

        assertThat(reminders()).hasSize(1);
    }

    private void window(Monitor in, Instant startsAt, Instant endsAt) {
        windows.add(maintenance.saveAndFlush(new MaintenanceWindow("Upgrade", startsAt, endsAt, List.of(in.getId()),
                "admin")).getId());
    }

    private Incident openIncident(Instant startedAt) {
        return incidents.saveAndFlush(new Incident(monitor.getId(), startedAt, 2, 2, "Connection refused"));
    }

    private List<WebhookDelivery> reminders() {
        return deliveries.findByWebhookIdOrderByIdAsc(webhook.getId()).stream()
                .filter(delivery -> delivery.getEvent().equals(WebhookEvent.REMINDER.value()))
                .toList();
    }

    private void markAll(WebhookDelivery.Status status) {
        for (WebhookDelivery delivery : deliveries.findByWebhookIdOrderByIdAsc(webhook.getId())) {
            if (status == WebhookDelivery.Status.SENT) {
                delivery.markSent(200);
            }
            deliveries.save(delivery);
        }
    }

    private Webhook extra(Webhook webhook) {
        Webhook saved = webhooks.save(webhook);
        extraWebhooks.add(saved);
        return saved;
    }

    private static Instant minutesAgo(int minutes) {
        return NOW.minus(Duration.ofMinutes(minutes));
    }
}
