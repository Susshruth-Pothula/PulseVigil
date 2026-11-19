package io.github.susshruthpothula.pulsevigil.check;

import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "pulsevigil.scheduler.enabled", havingValue = "true", matchIfMissing = true)
public class CheckScheduler {

    private static final Logger log = LoggerFactory.getLogger(CheckScheduler.class);

    private final CheckSchedulingService schedulingService;

    public CheckScheduler(CheckSchedulingService schedulingService) {
        this.schedulingService = schedulingService;
    }

    @Scheduled(fixedDelayString = "${pulsevigil.scheduler.poll-interval-ms}")
    public void queueDueChecks() {
        int queued = schedulingService.queueDueChecks(Instant.now());
        if (queued > 0) {
            log.debug("Queued {} checks", queued);
        }
    }
}
