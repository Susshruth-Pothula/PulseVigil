package io.github.susshruthpothula.pulsevigil.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.susshruthpothula.pulsevigil.check.CheckQueue;
import io.github.susshruthpothula.pulsevigil.check.CheckRegions;
import io.github.susshruthpothula.pulsevigil.check.CheckStatus;
import io.github.susshruthpothula.pulsevigil.incident.IncidentRepository;
import io.github.susshruthpothula.pulsevigil.live.LiveEventPublisher;
import io.github.susshruthpothula.pulsevigil.metrics.PulsevigilMetrics.DropReason;
import io.github.susshruthpothula.pulsevigil.metrics.PulsevigilMetrics.IncidentChange;
import io.github.susshruthpothula.pulsevigil.metrics.PulsevigilMetrics.WebhookOutcome;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import io.github.susshruthpothula.pulsevigil.webhook.WebhookDelivery;
import io.github.susshruthpothula.pulsevigil.webhook.WebhookDeliveryRepository;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class MetricNamesTest {

    private static final List<String> REGIONS = List.of("eu-central", "us-east");
    private static final Pattern SERIES = Pattern.compile("^(pulsevigil_[a-z_]+)(?:\\{(.*)})? .*$");
    private static final Pattern LABEL = Pattern.compile("([a-z_]+)=\"([^\"]*)\"");

    private static String scrape() {
        PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        PulsevigilMetrics metrics = new PulsevigilMetrics(registry);
        for (String region : REGIONS) {
            for (MonitorType type : MonitorType.values()) {
                for (CheckStatus status : CheckStatus.values()) {
                    metrics.checkCompleted(region, type, status, 250);
                }
            }
            for (DropReason reason : DropReason.values()) {
                metrics.checkDropped(region, reason);
            }
            metrics.checksQueued(region, 3);
        }
        for (IncidentChange change : IncidentChange.values()) {
            metrics.incidentChanged(change);
        }
        for (WebhookOutcome outcome : WebhookOutcome.values()) {
            metrics.webhookAttempt(outcome);
        }
        metrics.incidentEvaluation().record(Duration.ofMillis(40));
        metrics.webhookDelivery().record(Duration.ofMillis(80));

        IncidentRepository incidents = mock(IncidentRepository.class);
        when(incidents.countByResolvedAtIsNull()).thenReturn(2L);
        WebhookDeliveryRepository deliveries = mock(WebhookDeliveryRepository.class);
        when(deliveries.countByStatus(WebhookDelivery.Status.PENDING)).thenReturn(4L);
        CheckQueue queue = mock(CheckQueue.class);
        when(queue.length("eu-central")).thenReturn(7L);
        new MetricsGauges(registry, incidents, deliveries, queue, new CheckRegions(REGIONS),
                mock(LiveEventPublisher.class));
        return registry.scrape();
    }

    @Test
    void theScrapeHasExactlyTheseNames() {
        Set<String> names = new TreeSet<>();
        for (String line : scrape().split("\n")) {
            Matcher series = SERIES.matcher(line);
            if (series.matches()) {
                names.add(series.group(1));
            }
        }

        assertThat(names).containsExactlyInAnyOrder(
                "pulsevigil_checks_total",
                "pulsevigil_check_duration_seconds_bucket",
                "pulsevigil_check_duration_seconds_count",
                "pulsevigil_check_duration_seconds_sum",
                "pulsevigil_check_duration_seconds_max",
                "pulsevigil_checks_dropped_total",
                "pulsevigil_checks_queued_total",
                "pulsevigil_check_queue_length",
                "pulsevigil_incident_changes_total",
                "pulsevigil_incident_evaluation_seconds_count",
                "pulsevigil_incident_evaluation_seconds_sum",
                "pulsevigil_incident_evaluation_seconds_max",
                "pulsevigil_incidents_open",
                "pulsevigil_webhook_deliveries_total",
                "pulsevigil_webhook_delivery_seconds_count",
                "pulsevigil_webhook_delivery_seconds_sum",
                "pulsevigil_webhook_delivery_seconds_max",
                "pulsevigil_webhook_deliveries_pending",
                "pulsevigil_live_events_dropped_total");
    }

    @Test
    void everyLabelHasAFixedSetOfValues() {
        Map<String, Set<String>> allowed = new HashMap<>();
        allowed.put("region", Set.copyOf(REGIONS));
        allowed.put("type", Arrays.stream(MonitorType.values()).map(Enum::name).collect(Collectors.toSet()));
        allowed.put("status", Arrays.stream(CheckStatus.values()).map(Enum::name).collect(Collectors.toSet()));
        allowed.put("reason", lower(DropReason.values()));
        allowed.put("change", lower(IncidentChange.values()));
        allowed.put("outcome", lower(WebhookOutcome.values()));
        allowed.put("le", null);

        int checked = 0;
        for (String line : scrape().split("\n")) {
            Matcher series = SERIES.matcher(line);
            if (!series.matches() || series.group(2) == null) {
                continue;
            }
            Matcher label = LABEL.matcher(series.group(2));
            while (label.find()) {
                assertThat(allowed).as("label %s in %s", label.group(1), line).containsKey(label.group(1));
                Set<String> values = allowed.get(label.group(1));
                if (values != null) {
                    assertThat(values).as(line).contains(label.group(2));
                }
                checked++;
            }
        }
        assertThat(checked).isPositive();
    }

    @Test
    void theGaugesReadTheirSources() {
        String scrape = scrape();

        assertThat(scrape).contains("pulsevigil_incidents_open 2.0", "pulsevigil_webhook_deliveries_pending 4.0",
                "pulsevigil_check_queue_length{region=\"eu-central\"} 7.0",
                "pulsevigil_check_queue_length{region=\"us-east\"} 0.0");
    }

    @Test
    void aGaugeWhoseSourceFailsReportsNoValue() {
        assertThat(MetricsGauges.read("x", () -> {
            throw new IllegalStateException("database down");
        })).isNaN();
        assertThat(MetricsGauges.read("x", () -> 5)).isEqualTo(5.0);
    }

    private static Set<String> lower(Enum<?>[] values) {
        return Arrays.stream(values).map(value -> value.name().toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
    }
}
