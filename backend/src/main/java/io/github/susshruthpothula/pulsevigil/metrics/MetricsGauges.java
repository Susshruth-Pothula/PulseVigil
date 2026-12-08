package io.github.susshruthpothula.pulsevigil.metrics;

import io.github.susshruthpothula.pulsevigil.check.CheckQueue;
import io.github.susshruthpothula.pulsevigil.check.CheckRegions;
import io.github.susshruthpothula.pulsevigil.incident.IncidentRepository;
import io.github.susshruthpothula.pulsevigil.live.LiveEventPublisher;
import io.github.susshruthpothula.pulsevigil.webhook.WebhookDelivery;
import io.github.susshruthpothula.pulsevigil.webhook.WebhookDeliveryRepository;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class MetricsGauges {

    private static final Logger log = LoggerFactory.getLogger(MetricsGauges.class);

    public MetricsGauges(MeterRegistry registry, IncidentRepository incidents, WebhookDeliveryRepository deliveries,
                         CheckQueue queue, CheckRegions regions, LiveEventPublisher publisher) {
        Gauge.builder("pulsevigil.incidents.open", () -> read("open incidents", incidents::countByResolvedAtIsNull))
                .description("Incidents that are open right now")
                .strongReference(true)
                .register(registry);
        Gauge.builder("pulsevigil.webhook.deliveries.pending",
                        () -> read("pending deliveries",
                                () -> deliveries.countByStatus(WebhookDelivery.Status.PENDING)))
                .description("Webhook deliveries waiting to be sent")
                .strongReference(true)
                .register(registry);
        for (String region : regions.all()) {
            Gauge.builder("pulsevigil.check.queue.length", () -> read("queue length", () -> queue.length(region)))
                    .description("Checks waiting in a region's queue")
                    .tag("region", region)
                    .strongReference(true)
                    .register(registry);
        }
        FunctionCounter.builder("pulsevigil.live.events.dropped", publisher, LiveEventPublisher::droppedEvents)
                .description("Live events dropped because too many were waiting to be sent")
                .register(registry);
    }

    static double read(String what, LongSupplier query) {
        try {
            return query.getAsLong();
        } catch (RuntimeException e) {
            log.debug("Could not read {} for metrics: {}", what, e.getMessage());
            return Double.NaN;
        }
    }
}
