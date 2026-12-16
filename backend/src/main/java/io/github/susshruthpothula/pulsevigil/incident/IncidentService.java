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
import java.util.ArrayList;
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
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class IncidentService {

    private static final Logger log = LoggerFactory.getLogger(IncidentService.class);

    public enum Change { OPENED, REOPENED, RESOLVED, SUPPRESSED, NONE }

    public enum StatusFilter { OPEN, RESOLVED, ALL }

    static final int DEFAULT_LIMIT = 50;
    static final int MAX_LIMIT = 500;
    static final int MAX_EVENTS = 500;

    private static final Comparator<CheckResult> BY_TIME = Comparator.comparing(CheckResult::getCheckedAt);

    private final CheckResultRepository results;
    private final IncidentRepository incidents;
    private final OutageQuorum quorum;
    private final CheckRegions regions;
    private final MonitorRepository monitors;
    private final Duration flapCooldown;
    private final WebhookAlerts alerts;
    private final MaintenanceWindowRepository maintenance;
    private final ApplicationEventPublisher events;
    private final IncidentEventStore history;

    public IncidentService(CheckResultRepository results, IncidentRepository incidents, OutageQuorum quorum,
                           CheckRegions regions, MonitorRepository monitors,
                           @Value("${pulsevigil.incidents.flap-cooldown}") Duration flapCooldown,
                           WebhookAlerts alerts, MaintenanceWindowRepository maintenance,
                           ApplicationEventPublisher events, IncidentEventStore history) {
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
        this.history = history;
    }

    @Transactional
    public Change evaluate(Monitor monitor, Instant now) {
        Duration window = windowFor(monitor);
        Instant windowStart = now.minus(window);
        List<CheckResult> recent = results.findByMonitorIdAndCheckedAtAfter(monitor.getId(),
                now.minus(lookbackFor(monitor)));
        List<RegionResult> votes = recent.stream()
                .map(result -> new RegionResult(result.getRegion(), result.getStatus(), result.getCheckedAt()))
                .toList();
        QuorumDecision decision = quorum.decide(votes, regions.all(), now, window);
        Optional<Incident> open = incidents.findByMonitorIdAndResolvedAtIsNull(monitor.getId());

        if (decision.verdict() == QuorumDecision.Verdict.DOWN && open.isEmpty()) {
            if (maintenance.isUnderMaintenance(monitor.getId(), now)) {
                log.debug("Monitor {} is down in {} of {} regions, but under maintenance", monitor.getId(),
                        decision.downRegions(), regions.all().size());
                return Change.SUPPRESSED;
            }
            Optional<Incident> flapping = incidents.findFirstByMonitorIdOrderByStartedAtDescIdDesc(monitor.getId())
                    .filter(latest -> withinCooldown(latest, now));
            if (flapping.isPresent()) {
                Incident incident = flapping.get();
                Instant at = now.isBefore(incident.getResolvedAt()) ? incident.getResolvedAt() : now;
                incident.reopen(at, decision.downRegions(), decision.requiredRegions(), latestError(recent));
                incidents.saveAndFlush(incident);
                recordQuorum(incident, IncidentEventKind.REOPENED, incident.getLastReopenedAt(), decision, window,
                        windowStart, recent);
                log.info("Monitor {} is down again in {} of {} regions, reopened incident {} ({} times now)",
                        monitor.getId(), decision.downRegions(), regions.all().size(), incident.getId(),
                        incident.getReopenCount());
                alerts.incidentChanged(WebhookEvent.REOPENED, incident, monitor, now);
                live(incident, IncidentChange.REOPENED);
                return Change.REOPENED;
            }
            Incident incident = incidents.saveAndFlush(new Incident(monitor.getId(), now, decision.downRegions(),
                    decision.requiredRegions(), latestError(recent)));
            recordQuorum(incident, IncidentEventKind.OPENED, incident.getStartedAt(), decision, window,
                    windowStart, recent);
            log.info("Monitor {} is down in {} of {} regions, opened incident {}", monitor.getId(),
                    decision.downRegions(), regions.all().size(), incident.getId());
            alerts.incidentChanged(WebhookEvent.OPENED, incident, monitor, now);
            live(incident, IncidentChange.OPENED);
            return Change.OPENED;
        }
        if (decision.verdict() == QuorumDecision.Verdict.UP && open.isPresent()) {
            open.get().resolve(now);
            incidents.saveAndFlush(open.get());
            recordQuorum(open.get(), IncidentEventKind.RESOLVED, open.get().getResolvedAt(), decision,
                    window, windowStart, recent);
            log.info("Monitor {} is back up, resolved incident {}", monitor.getId(), open.get().getId());
            alerts.incidentChanged(WebhookEvent.RESOLVED, open.get(), monitor, now);
            live(open.get(), IncidentChange.RESOLVED);
            return Change.RESOLVED;
        }
        return Change.NONE;
    }

    private void recordQuorum(Incident incident, IncidentEventKind kind, Instant at, QuorumDecision decision,
                              Duration window, Instant windowStart, List<CheckResult> recent) {
        Map<String, CheckResult> latest = latestPerRegion(recent);
        List<RecordedVote> votes = new ArrayList<>(regions.all().size());
        for (String region : regions.all()) {
            CheckResult result = latest.get(region);
            votes.add(result == null ? RecordedVote.noData(region) : RecordedVote.of(result, windowStart));
        }
        history.record(incident.getId(), kind, at, decision.upRegions(), decision.downRegions(),
                decision.requiredRegions(), window.toMillis(), votes, null);
    }

    private void live(Incident incident, IncidentChange change) {
        events.publishEvent(new LiveEvent.IncidentChanged(incident.getId(), incident.getMonitorId(), change));
    }

    private boolean withinCooldown(Incident latest, Instant now) {
        return canReopen(latest, flapCooldown, now);
    }

    public static boolean canReopen(Incident latest, Duration flapCooldown, Instant now) {
        if (flapCooldown.isZero()) {
            return false;
        }
        return !latest.isOpen() && now.isBefore(latest.getResolvedAt().plus(flapCooldown));
    }

    public Duration flapCooldown() {
        return flapCooldown;
    }

    @Transactional
    public IncidentResponse acknowledge(long id, String by, Instant now) {
        Incident incident = incidents.findById(id)
                .orElseThrow(() -> new NotFoundException("Incident " + id + " not found"));
        if (!incident.isOpen()) {
            throw new ConflictException("Incident " + id + " is already resolved");
        }
        if (incident.acknowledge(by, now)) {
            incidents.saveAndFlush(incident);
            history.record(incident.getId(), IncidentEventKind.ACKNOWLEDGED, incident.getAcknowledgedAt(), null, null,
                    null, null, null, by);
            log.info("Incident {} acknowledged by {}", id, by);
            live(incident, IncidentChange.ACKNOWLEDGED);
        }
        return IncidentResponse.from(incident, monitorName(incident.getMonitorId()));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public IncidentDetailResponse detail(long id) {
        Incident incident = incidents.findById(id)
                .orElseThrow(() -> new NotFoundException("Incident " + id + " not found"));
        List<IncidentEventResponse> newest = history.newest(id, MAX_EVENTS);
        IncidentEventStore.Summary summary = history.summary(id);
        int unrecordedReopens = (int) Math.max(0, incident.getReopenCount() - summary.reopens());
        return new IncidentDetailResponse(IncidentResponse.from(incident, monitorName(incident.getMonitorId())),
                newest, summary.total() - newest.size(), summary.backfilled(), unrecordedReopens);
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

    public static Duration windowFor(Monitor monitor) {
        return Duration.ofSeconds(2L * monitor.getIntervalSeconds()).plusMillis(monitor.getTimeoutMs());
    }

    public static Duration lookbackFor(Monitor monitor) {
        return windowFor(monitor).multipliedBy(2);
    }

    private Map<String, CheckResult> latestPerRegion(List<CheckResult> recent) {
        return recent.stream()
                .filter(result -> regions.all().contains(result.getRegion()))
                .collect(Collectors.toMap(CheckResult::getRegion, result -> result, BinaryOperator.maxBy(BY_TIME)));
    }

    private String latestError(List<CheckResult> recent) {
        return latestPerRegion(recent).values().stream()
                .filter(result -> result.getStatus() == CheckStatus.DOWN)
                .max(BY_TIME)
                .map(CheckResult::getError)
                .orElse(null);
    }
}
