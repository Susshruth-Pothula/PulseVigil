package io.github.susshruthpothula.pulsevigil.quorum.live;

import io.github.susshruthpothula.pulsevigil.check.CheckRegions;
import io.github.susshruthpothula.pulsevigil.check.CheckStatus;
import io.github.susshruthpothula.pulsevigil.common.NotFoundException;
import io.github.susshruthpothula.pulsevigil.incident.Incident;
import io.github.susshruthpothula.pulsevigil.incident.IncidentRepository;
import io.github.susshruthpothula.pulsevigil.incident.IncidentService;
import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindowRepository;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.quorum.OutageQuorum;
import io.github.susshruthpothula.pulsevigil.quorum.QuorumDecision;
import io.github.susshruthpothula.pulsevigil.quorum.RegionResult;
import io.github.susshruthpothula.pulsevigil.quorum.live.QuorumResponses.IncidentRef;
import io.github.susshruthpothula.pulsevigil.quorum.live.QuorumResponses.MonitorQuorum;
import io.github.susshruthpothula.pulsevigil.quorum.live.QuorumResponses.MonitorQuorumResponse;
import io.github.susshruthpothula.pulsevigil.quorum.live.QuorumResponses.QuorumPage;
import io.github.susshruthpothula.pulsevigil.quorum.live.QuorumResponses.RegionVote;
import io.github.susshruthpothula.pulsevigil.quorum.live.QuorumResponses.VoteState;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class QuorumService {

    static final int DEFAULT_LIMIT = 100;
    static final int MAX_LIMIT = 100;

    static final String LATEST_SQL = """
            SELECT DISTINCT ON (r.monitor_id, r.region)
                   r.monitor_id, r.region, r.status, r.checked_at, r.response_time_ms, r.status_code, r.error
            FROM check_results r
            JOIN (VALUES %s) AS b (monitor_id, since) ON r.monitor_id = b.monitor_id AND r.checked_at > b.since
            WHERE r.checked_at > ? AND r.region IN (%s)
            ORDER BY r.monitor_id, r.region, r.checked_at DESC
            """;

    private final JdbcTemplate jdbc;
    private final MonitorRepository monitors;
    private final IncidentRepository incidents;
    private final MaintenanceWindowRepository maintenance;
    private final OutageQuorum quorum;
    private final CheckRegions regions;
    private final IncidentService incidentService;
    private final long evaluationIntervalMs;

    public QuorumService(JdbcTemplate jdbc, MonitorRepository monitors, IncidentRepository incidents,
                         MaintenanceWindowRepository maintenance, OutageQuorum quorum, CheckRegions regions,
                         IncidentService incidentService,
                         @Value("${pulsevigil.incidents.evaluate-interval-ms}") long evaluationIntervalMs) {
        this.jdbc = jdbc;
        this.monitors = monitors;
        this.incidents = incidents;
        this.maintenance = maintenance;
        this.quorum = quorum;
        this.regions = regions;
        this.incidentService = incidentService;
        this.evaluationIntervalMs = evaluationIntervalMs;
    }

    @Transactional(readOnly = true)
    public QuorumPage page(long after, int limit, Instant now) {
        int size = Math.clamp(limit, 1, MAX_LIMIT);
        List<Monitor> found = monitors.findByIdGreaterThanOrderByIdAsc(after, PageRequest.of(0, size + 1));
        boolean more = found.size() > size;
        List<Monitor> page = more ? found.subList(0, size) : found;
        Long nextAfter = more ? page.getLast().getId() : null;
        return new QuorumPage(now, regions.all(), evaluationIntervalMs, evaluate(page, now), nextAfter);
    }

    @Transactional(readOnly = true)
    public MonitorQuorumResponse forMonitor(long monitorId, Instant now) {
        Monitor monitor = monitors.findById(monitorId)
                .orElseThrow(() -> new NotFoundException("Monitor " + monitorId + " not found"));
        return new MonitorQuorumResponse(now, regions.all(), evaluationIntervalMs,
                evaluate(List.of(monitor), now).getFirst());
    }

    static Duration lookbackFor(Monitor monitor) {
        return IncidentService.windowFor(monitor).multipliedBy(2);
    }

    private List<MonitorQuorum> evaluate(List<Monitor> page, Instant now) {
        if (page.isEmpty()) {
            return List.of();
        }
        List<Long> ids = page.stream().map(Monitor::getId).toList();
        Map<Long, Map<String, Latest>> latest = latestResults(page, now);
        Set<Long> underMaintenance = new HashSet<>(maintenance.findMonitorIdsUnderMaintenance(now));
        Duration cooldown = incidentService.flapCooldown();
        Map<Long, Incident> recent = new HashMap<>();
        for (Incident incident : incidents.findRecentForMonitors(ids, now.minus(cooldown),
                PageRequest.of(0, 2 * ids.size()))) {
            recent.putIfAbsent(incident.getMonitorId(), incident);
        }

        List<MonitorQuorum> answers = new ArrayList<>(page.size());
        for (Monitor monitor : page) {
            Duration window = IncidentService.windowFor(monitor);
            Map<String, Latest> byRegion = latest.getOrDefault(monitor.getId(), Map.of());
            List<RegionResult> votes = byRegion.values().stream()
                    .map(result -> new RegionResult(result.region(), result.status(), result.checkedAt()))
                    .toList();
            QuorumDecision decision = quorum.decide(votes, regions.all(), now, window);

            Incident incident = recent.get(monitor.getId());
            boolean open = incident != null && incident.isOpen();
            boolean canReopen = incident != null && IncidentService.canReopen(incident, cooldown, now);
            boolean inMaintenance = underMaintenance.contains(monitor.getId());
            QuorumSituation situation = QuorumSituation.of(monitor.isEnabled(), decision.verdict(), open,
                    inMaintenance, canReopen);

            answers.add(new MonitorQuorum(monitor.getId(), window.toMillis(), decision.verdict(),
                    decision.upRegions(), decision.downRegions(), decision.requiredRegions(),
                    regionVotes(byRegion, now.minus(window)), situation, IncidentRef.from(incident), inMaintenance,
                    canReopen ? incident.getResolvedAt().plus(cooldown) : null));
        }
        return answers;
    }

    private List<RegionVote> regionVotes(Map<String, Latest> byRegion, Instant windowStart) {
        List<RegionVote> votes = new ArrayList<>(regions.all().size());
        for (String region : regions.all()) {
            Latest result = byRegion.get(region);
            if (result == null) {
                votes.add(RegionVote.noData(region));
                continue;
            }
            VoteState state;
            if (!result.checkedAt().isAfter(windowStart)) {
                state = VoteState.STALE;
            } else {
                state = result.status() == CheckStatus.UP ? VoteState.UP : VoteState.DOWN;
            }
            votes.add(new RegionVote(region, state, result.checkedAt(), result.status(), result.responseTimeMs(),
                    result.statusCode(), result.error()));
        }
        return votes;
    }

    private Map<Long, Map<String, Latest>> latestResults(List<Monitor> page, Instant now) {
        List<Object> args = new ArrayList<>();
        Instant earliest = now;
        for (Monitor monitor : page) {
            Instant since = now.minus(lookbackFor(monitor));
            args.add(monitor.getId());
            args.add(Timestamp.from(since));
            if (since.isBefore(earliest)) {
                earliest = since;
            }
        }
        args.add(Timestamp.from(earliest));
        args.addAll(regions.all());
        String sql = LATEST_SQL.formatted(
                String.join(", ", Collections.nCopies(page.size(), "(CAST(? AS bigint), CAST(? AS timestamptz))")),
                String.join(", ", Collections.nCopies(regions.all().size(), "?")));

        Map<Long, Map<String, Latest>> found = new HashMap<>();
        jdbc.query(sql, rs -> {
            Latest result = new Latest(rs.getString("region"), CheckStatus.valueOf(rs.getString("status")),
                    rs.getTimestamp("checked_at").toInstant(), rs.getInt("response_time_ms"),
                    rs.getObject("status_code", Integer.class), rs.getString("error"));
            found.computeIfAbsent(rs.getLong("monitor_id"), id -> new HashMap<>()).put(result.region(), result);
        }, args.toArray());
        return found;
    }

    private record Latest(String region, CheckStatus status, Instant checkedAt, int responseTimeMs,
                          Integer statusCode, String error) {
    }
}
