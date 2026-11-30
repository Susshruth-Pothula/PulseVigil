package io.github.susshruthpothula.pulsevigil.incident;

import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import java.time.Instant;
import org.slf4j.Logger;
import org.hibernate.exception.ConstraintViolationException;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Checks every enabled monitor for incidents to open or resolve. Runs in the main backend, not in the agents.
 * Each monitor is evaluated in its own transaction, so a problem with one doesn't stop the others.
 */
@Component
@ConditionalOnProperty(name = "pulsevigil.incidents.enabled", havingValue = "true", matchIfMissing = true)
public class IncidentDetector {

    private static final Logger log = LoggerFactory.getLogger(IncidentDetector.class);

    private final MonitorRepository monitors;
    private final IncidentService incidents;

    public IncidentDetector(MonitorRepository monitors, IncidentService incidents) {
        this.monitors = monitors;
        this.incidents = incidents;
    }

    @Scheduled(fixedDelayString = "${pulsevigil.incidents.evaluate-interval-ms}")
    public void evaluateAll() {
        Instant now = Instant.now();
        for (Monitor monitor : monitors.findByEnabledTrueOrderByIdAsc()) {
            try {
                incidents.evaluate(monitor, now);
            } catch (RuntimeException e) {
                if (isDuplicateOpenIncident(e)) {
                    // another instance opened the same incident a moment earlier, the unique index stopped this one
                    log.debug("Incident for monitor {} was already opened elsewhere", monitor.getId());
                    continue;
                }
                // anything else is unexpected, e.g. the monitor was deleted meanwhile or a broken constraint
                log.warn("Could not evaluate incidents for monitor {}: {}", monitor.getId(), e.getMessage());
            }
        }
    }

    /** Only a clash on the one-open-incident index is the expected race. Other constraint errors are real problems. */
    static boolean isDuplicateOpenIncident(Throwable e) {
        if (!(e instanceof DataIntegrityViolationException)) {
            return false;
        }
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation
                    && Incident.ONE_OPEN_PER_MONITOR.equalsIgnoreCase(violation.getConstraintName())) {
                return true;
            }
        }
        return false;
    }
}
