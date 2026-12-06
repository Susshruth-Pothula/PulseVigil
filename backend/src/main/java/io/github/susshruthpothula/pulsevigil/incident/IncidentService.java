package io.github.susshruthpothula.pulsevigil.incident;

import io.github.susshruthpothula.pulsevigil.check.CheckRegions;
import io.github.susshruthpothula.pulsevigil.check.CheckResult;
import io.github.susshruthpothula.pulsevigil.check.CheckResultRepository;
import io.github.susshruthpothula.pulsevigil.check.CheckStatus;
import io.github.susshruthpothula.pulsevigil.common.ConflictException;
import io.github.susshruthpothula.pulsevigil.common.NotFoundException;
import io.github.susshruthpothula.pulsevigil.live.LiveEvent;
import io.github.susshruthpothula.pulsevigil.live.LiveEvent.IncidentChange;
import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindowRepository;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.quorum.OutageQuorum;
import io.github.susshruthpothula.pulsevigil.quorum.QuorumDecision;
import io.github.susshruthpothula.pulsevigil.quorum.RegionResult;
import io.github.susshruthpothula.pulsevigil.webhook.WebhookAlerts;
import io.github.susshruthpothula.pulsevigil.webhook.WebhookEvent;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BinaryOperator;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Opens an incident when the regions agree a monitor is down, and resolves it when they agree it's back up.
 * When they don't agree either way (UNKNOWN), nothing changes, so one region on its own can't open,
 * reopen or close an incident.
 *
 * <p>Flap cooldown: if the monitor goes down again within {@code flap-cooldown} after its last incident
 * was resolved, that incident is reopened instead of opening a new one. One unstable outage stays one incident.
 *
 * <p>Maintenance: while a monitor is in an active maintenance window, nothing opens or reopens for it. An incident
 * that's already open still resolves, good news isn't held back. If it's still down when the window ends, an
 * incident opens on the next round.
 */
@Service
public class IncidentService {

    private static final Logger log = LoggerFactory.getLogger(IncidentService.class);

    // SUPPRESSED: it would have opened or reopened, but the monitor is under maintenance
    public enum Change { OPENED, REOPENED, RESOLVED, SUPPRESSED, NONE }

    public enum StatusFilter { OPEN, RESOLVED, ALL }

    static final int DEFAULT_LIMIT = 50;
    static final int MAX_LIMIT = 500;

    private final CheckResultRepository results;
    private final IncidentRepository incidents;
    private final OutageQuorum quorum;
    private final CheckRegions regions;
    private final MonitorRepository monitors;
    private final Duration flapCooldown;
    private final WebhookAlerts alerts;
    private final MaintenanceWindowRepository maintenance;
    private final ApplicationEventPublisher events;

    public IncidentService(CheckResultRepository results, IncidentRepository incidents, OutageQuorum quorum,
                           CheckRegions regions, MonitorRepository monitors,
                           @Value("${pulsevigil.incidents.flap-cooldown}") Duration flapCooldown,
                           WebhookAlerts alerts, MaintenanceWindowRepository maintenance,
                           ApplicationEventPublisher events) {
        if (flapCooldown.isNegative()) {
            throw new IllegalStateException("pulsevigil.incidents.flap-cooldown can't be negative, was " + flapCooldown);
        }
        this.results = results;
        this.incidents = incidents;
        this.quorum = quorum;
        this.regions = regions;
        this.monitors = monitors;
        this.flapCooldown = flapCooldown;
        this.alerts = alerts;
        this.maintenance = maintenance;
        this.events = events;
    }

    @Transactional
    public Change evaluate(Monitor monitor, Instant now) {
        Duration window = windowFor(monitor);
        List<CheckResult> recent = results.findByMonitorIdAndCheckedAtAfter(monitor.getId(), now.minus(window));
        List<RegionResult> votes = recent.stream()
                .map(result -> new RegionResult(result.getRegion(), result.getStatus(), result.getCheckedAt()))
                .toList();
        QuorumDecision decision = quorum.decide(votes, regions.all(), now, window);
        Optional<Incident> open = incidents.findByMonitorIdAndResolvedAtIsNull(monitor.getId());

        // saveAndFlush everywhere below, so a clash (unique index or version) fails here, not later on commit
        if (decision.verdict() == QuorumDecision.Verdict.DOWN && open.isEmpty()) {
            // before the cooldown check, so a reopen is held back too
            if (maintenance.isUnderMaintenance(monitor.getId(), now)) {
                // debug: it would say this every round for the whole window
                log.debug("Monitor {} is down in {} of {} regions, but under maintenance", monitor.getId(),
                        decision.downRegions(), regions.all().size());
                return Change.SUPPRESSED;
            }
            Optional<Incident> flapping = incidents.findFirstByMonitorIdOrderByStartedAtDescIdDesc(monitor.getId())
                    .filter(latest -> withinCooldown(latest, now));
            if (flapping.isPresent()) {
                Incident incident = flapping.get();
                // with several instances the other one's clock may be a little ahead, never reopen before resolved_at
                Instant at = now.isBefore(incident.getResolvedAt()) ? incident.getResolvedAt() : now;
                incident.reopen(at, decision.downRegions(), decision.requiredRegions(), latestError(recent));
                incidents.saveAndFlush(incident);
                log.info("Monitor {} is down again in {} of {} regions, reopened incident {} ({} times now)",
                        monitor.getId(), decision.downRegions(), regions.all().size(), incident.getId(),
                        incident.getReopenCount());
                // same transaction as the change, so the alert is saved together with it or not at all
                alerts.incidentChanged(WebhookEvent.REOPENED, incident, monitor, now);
                live(incident, IncidentChange.REOPENED);
                return Change.REOPENED;
            }
            Incident incident = incidents.saveAndFlush(new Incident(monitor.getId(), now, decision.downRegions(),
                    decision.requiredRegions(), latestError(recent)));
            log.info("Monitor {} is down in {} of {} regions, opened incident {}", monitor.getId(),
                    decision.downRegions(), regions.all().size(), incident.getId());
            alerts.incidentChanged(WebhookEvent.OPENED, incident, monitor, now);
            live(incident, IncidentChange.OPENED);
            return Change.OPENED;
        }
        if (decision.verdict() == QuorumDecision.Verdict.UP && open.isPresent()) {
            open.get().resolve(now);
            incidents.saveAndFlush(open.get());
            log.info("Monitor {} is back up, resolved incident {}", monitor.getId(), open.get().getId());
            alerts.incidentChanged(WebhookEvent.RESOLVED, open.get(), monitor, now);
            live(open.get(), IncidentChange.RESOLVED);
            return Change.RESOLVED;
        }
        return Change.NONE;
    }

    // sent to dashboards only once this transaction commits (see LiveEventPublisher)
    private void live(Incident incident, IncidentChange change) {
        events.publishEvent(new LiveEvent.IncidentChanged(incident.getId(), incident.getMonitorId(), change));
    }

    // counted from when it was resolved, not when it started
    private boolean withinCooldown(Incident latest, Instant now) {
        // 0 means off. Checked first: if another instance's clock is ahead, resolved_at can be after our
        // now, and the time comparison alone would still say "within".
        if (flapCooldown.isZero()) {
            return false;
        }
        return !latest.isOpen() && now.isBefore(latest.getResolvedAt().plus(flapCooldown));
    }

    /**
     * Acknowledges an open incident. Acknowledging again keeps the first acknowledgement.
     * A resolved incident can't be acknowledged (409). If the detector changed the incident at the same
     * moment, the version check fails and the caller gets a 409 too.
     */
    @Transactional
    public IncidentResponse acknowledge(long id, String by, Instant now) {
        Incident incident = incidents.findById(id)
                .orElseThrow(() -> new NotFoundException("Incident " + id + " not found"));
        if (!incident.isOpen()) {
            throw new ConflictException("Incident " + id + " is already resolved");
        }
        if (incident.acknowledge(by, now)) {
            incidents.saveAndFlush(incident);
            log.info("Incident {} acknowledged by {}", id, by);
            live(incident, IncidentChange.ACKNOWLEDGED);
        }
        return IncidentResponse.from(incident, monitorName(incident.getMonitorId()));
    }

    @Transactional(readOnly = true)
    public List<IncidentResponse> list(StatusFilter status, int limit) {
        PageRequest page = PageRequest.of(0, Math.clamp(limit, 1, MAX_LIMIT));
        List<Incident> found = switch (status) {
            case OPEN -> incidents.findByResolvedAtIsNullOrderByStartedAtDescIdDesc(page);
            case RESOLVED -> incidents.findByResolvedAtIsNotNullOrderByStartedAtDescIdDesc(page);
            case ALL -> incidents.findAllByOrderByStartedAtDescIdDesc(page);
        };
        Map<Long, String> names = monitors.findAllById(found.stream().map(Incident::getMonitorId).distinct().toList())
                .stream().collect(Collectors.toMap(Monitor::getId, Monitor::getName));
        return found.stream().map(incident -> IncidentResponse.from(incident, names.get(incident.getMonitorId()))).toList();
    }

    @Transactional(readOnly = true)
    public List<IncidentResponse> forMonitor(long monitorId, int limit) {
        Monitor monitor = monitors.findById(monitorId)
                .orElseThrow(() -> new NotFoundException("Monitor " + monitorId + " not found"));
        PageRequest page = PageRequest.of(0, Math.clamp(limit, 1, MAX_LIMIT));
        return incidents.findByMonitorIdOrderByStartedAtDescIdDesc(monitorId, page).stream()
                .map(incident -> IncidentResponse.from(incident, monitor.getName()))
                .toList();
    }

    private String monitorName(long monitorId) {
        return monitors.findById(monitorId).map(Monitor::getName).orElse(null);
    }

    /**
     * How far back results still count. A region's newest result can be almost one interval old plus the
     * time the check took, so two intervals plus the timeout always holds each region's latest result,
     * with room for one slow or late check.
     */
    static Duration windowFor(Monitor monitor) {
        return Duration.ofSeconds(2L * monitor.getIntervalSeconds()).plusMillis(monitor.getTimeoutMs());
    }

    /**
     * Why it's down: the newest error among the regions that are down right now. Like the quorum, each
     * configured region only counts with its latest result, so a region that failed once and then
     * recovered can't be blamed.
     */
    private String latestError(List<CheckResult> recent) {
        Comparator<CheckResult> byTime = Comparator.comparing(CheckResult::getCheckedAt);
        Map<String, CheckResult> latestPerRegion = recent.stream()
                .filter(result -> regions.all().contains(result.getRegion()))
                .collect(Collectors.toMap(CheckResult::getRegion, result -> result, BinaryOperator.maxBy(byTime)));
        return latestPerRegion.values().stream()
                .filter(result -> result.getStatus() == CheckStatus.DOWN)
                .max(byTime)
                .map(CheckResult::getError)
                .orElse(null);
    }
}
