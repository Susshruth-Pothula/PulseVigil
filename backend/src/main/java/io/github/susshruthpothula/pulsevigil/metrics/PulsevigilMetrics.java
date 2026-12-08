package io.github.susshruthpothula.pulsevigil.metrics;

import io.github.susshruthpothula.pulsevigil.check.CheckStatus;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.Locale;
import org.springframework.stereotype.Component;

@Component
public class PulsevigilMetrics {

    public enum DropReason { STALE, UNREADABLE, ERROR, UNSAVED }

    public enum IncidentChange { OPENED, REOPENED, RESOLVED, SUPPRESSED }

    public enum WebhookOutcome { SENT, RETRY, FAILED }

    static final Duration[] CHECK_BUCKETS = {
            Duration.ofMillis(100), Duration.ofMillis(250), Duration.ofMillis(500), Duration.ofSeconds(1),
            Duration.ofMillis(2500), Duration.ofSeconds(5), Duration.ofSeconds(10)
    };

    private final MeterRegistry registry;

    public PulsevigilMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public MeterRegistry registry() {
        return registry;
    }

    public void checkCompleted(String region, MonitorType type, CheckStatus status, int responseTimeMs) {
        Counter.builder("pulsevigil.checks")
                .description("Checks that ran to an UP or DOWN outcome")
                .tag("region", region).tag("type", type.name()).tag("status", status.name())
                .register(registry).increment();
        Timer.builder("pulsevigil.check.duration")
                .description("How long checks took")
                .tag("region", region).tag("type", type.name())
                .serviceLevelObjectives(CHECK_BUCKETS)
                .register(registry).record(Duration.ofMillis(Math.max(0, responseTimeMs)));
    }

    public void checkDropped(String region, DropReason reason) {
        Counter.builder("pulsevigil.checks.dropped")
                .description("Checks that were skipped or whose result was lost")
                .tag("region", region).tag("reason", label(reason))
                .register(registry).increment();
    }

    public void checksQueued(String region, int count) {
        Counter.builder("pulsevigil.checks.queued")
                .description("Checks the scheduler put on a region's queue")
                .tag("region", region)
                .register(registry).increment(count);
    }

    public void incidentChanged(IncidentChange change) {
        Counter.builder("pulsevigil.incident.changes")
                .description("Incidents opened, reopened, resolved, or held back by maintenance")
                .tag("change", label(change))
                .register(registry).increment();
    }

    public Timer incidentEvaluation() {
        return Timer.builder("pulsevigil.incident.evaluation")
                .description("How long one round over all monitors took")
                .register(registry);
    }

    public void webhookAttempt(WebhookOutcome outcome) {
        Counter.builder("pulsevigil.webhook.deliveries")
                .description("Webhook delivery attempts by outcome")
                .tag("outcome", label(outcome))
                .register(registry).increment();
    }

    public Timer webhookDelivery() {
        return Timer.builder("pulsevigil.webhook.delivery")
                .description("How long sending one webhook request took")
                .register(registry);
    }

    private static String label(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
