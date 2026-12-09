package io.github.susshruthpothula.pulsevigil.retention;

import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "pulsevigil.retention.enabled", havingValue = "true", matchIfMissing = true)
public class DataRetentionJob {

    private static final Logger log = LoggerFactory.getLogger(DataRetentionJob.class);

    private final DataRetention retention;

    public DataRetentionJob(DataRetention retention) {
        this.retention = retention;
    }

    @Scheduled(initialDelayString = "${pulsevigil.retention.initial-delay-ms}",
            fixedDelayString = "${pulsevigil.retention.run-interval-ms}")
    public void run() {
        try {
            retention.dropOldData(Instant.now());
        } catch (RuntimeException e) {
            log.warn("Could not delete old data: {}", e.getMessage());
        }
    }
}
