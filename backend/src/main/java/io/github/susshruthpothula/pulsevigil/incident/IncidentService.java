package io.github.susshruthpothula.pulsevigil.incident;

import io.github.susshruthpothula.pulsevigil.check.CheckRegions;
import io.github.susshruthpothula.pulsevigil.check.CheckResult;
import io.github.susshruthpothula.pulsevigil.check.CheckResultRepository;
import io.github.susshruthpothula.pulsevigil.check.CheckStatus;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.quorum.OutageQuorum;
import io.github.susshruthpothula.pulsevigil.quorum.QuorumDecision;
import io.github.susshruthpothula.pulsevigil.quorum.RegionResult;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Opens an incident when the regions agree a monitor is down, and resolves it when they agree it's back up.
 * When they don't agree either way (UNKNOWN), nothing changes, so one region on its own can't open
 * or close an incident.
 */
@Service
public class IncidentService {

    private static final Logger log = LoggerFactory.getLogger(IncidentService.class);

    public enum Change { OPENED, RESOLVED, NONE }

    private final CheckResultRepository results;
    private final IncidentRepository incidents;
    private final OutageQuorum quorum;
    private final CheckRegions regions;

    public IncidentService(CheckResultRepository results, IncidentRepository incidents, OutageQuorum quorum,
                           CheckRegions regions) {
        this.results = results;
        this.incidents = incidents;
        this.quorum = quorum;
        this.regions = regions;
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

        if (decision.verdict() == QuorumDecision.Verdict.DOWN && open.isEmpty()) {
            // saveAndFlush, so a second open incident fails here on the unique index and not later on commit
            Incident incident = incidents.saveAndFlush(new Incident(monitor.getId(), now, decision.downRegions(),
                    decision.requiredRegions(), latestError(recent)));
            log.info("Monitor {} is down in {} of {} regions, opened incident {}", monitor.getId(),
                    decision.downRegions(), regions.all().size(), incident.getId());
            return Change.OPENED;
        }
        if (decision.verdict() == QuorumDecision.Verdict.UP && open.isPresent()) {
            open.get().resolve(now);
            log.info("Monitor {} is back up, resolved incident {}", monitor.getId(), open.get().getId());
            return Change.RESOLVED;
        }
        return Change.NONE;
    }

    /**
     * How far back results still count. A region's newest result can be almost one interval old plus the
     * time the check took, so two intervals plus the timeout always holds each region's latest result,
     * with room for one slow or late check.
     */
    static Duration windowFor(Monitor monitor) {
        return Duration.ofSeconds(2L * monitor.getIntervalSeconds()).plusMillis(monitor.getTimeoutMs());
    }

    // the newest error from a configured region, to show why it's down
    private String latestError(List<CheckResult> recent) {
        return recent.stream()
                .filter(result -> result.getStatus() == CheckStatus.DOWN && regions.all().contains(result.getRegion()))
                .max(Comparator.comparing(CheckResult::getCheckedAt))
                .map(CheckResult::getError)
                .orElse(null);
    }
}
