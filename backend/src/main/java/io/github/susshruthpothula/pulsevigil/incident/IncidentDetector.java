package io.github.susshruthpothula.pulsevigil.incident;

import io.github.susshruthpothula.pulsevigil.metrics.PulsevigilMetrics;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import java.time.Instant;
import org.slf4j.Logger;
import org.hibernate.exception.ConstraintViolationException;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "pulsevigil.incidents.enabled", havingValue = "true", matchIfMissing = true)
public class IncidentDetector {

    private static final Logger log = LoggerFactory.getLogger(IncidentDetector.class);

    private final MonitorRepository monitors;
    private final IncidentService incidents;
    private final PulsevigilMetrics metrics;

    public IncidentDetector(MonitorRepository monitors, IncidentService incidents, PulsevigilMetrics metrics) {
        this.monitors = monitors;
        this.incidents = incidents;
        this.metrics = metrics;
    }

    @Scheduled(fixedDelayString = "${pulsevigil.incidents.evaluate-interval-ms}")
    public void evaluateAll() {
        metrics.incidentEvaluation().record(this::evaluateRound);
    }

    private void evaluateRound() {
        Instant now = Instant.now();
        for (Monitor monitor : monitors.findByEnabledTrueOrderByIdAsc()) {
            try {
                count(incidents.evaluate(monitor, now));
            } catch (RuntimeException e) {
                if (isDuplicateOpenIncident(e)) {
                    log.debug("Incident for monitor {} was already opened elsewhere", monitor.getId());
                    continue;
                }
                if (isIncidentChangedElsewhere(e)) {
                    log.debug("Incident for monitor {} was changed elsewhere at the same time", monitor.getId());
                    continue;
                }
                log.warn("Could not evaluate incidents for monitor {}: {}", monitor.getId(), e.getMessage());
            }
        }
    }

    private void count(IncidentService.Change change) {
        switch (change) {
            case OPENED -> metrics.incidentChanged(PulsevigilMetrics.IncidentChange.OPENED);
            case REOPENED -> metrics.incidentChanged(PulsevigilMetrics.IncidentChange.REOPENED);
            case RESOLVED -> metrics.incidentChanged(PulsevigilMetrics.IncidentChange.RESOLVED);
            case SUPPRESSED -> metrics.incidentChanged(PulsevigilMetrics.IncidentChange.SUPPRESSED);
            case NONE -> {
            }
        }
    }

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

    static boolean isIncidentChangedElsewhere(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof ObjectOptimisticLockingFailureException conflict
                    && Incident.class.getName().equals(conflict.getPersistentClassName())) {
                return true;
            }
        }
        return false;
    }
}
