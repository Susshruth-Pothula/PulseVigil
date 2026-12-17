package io.github.susshruthpothula.pulsevigil.quorum.live;

import io.github.susshruthpothula.pulsevigil.check.CheckErrors;
import io.github.susshruthpothula.pulsevigil.check.CheckStatus;
import io.github.susshruthpothula.pulsevigil.incident.Incident;
import io.github.susshruthpothula.pulsevigil.quorum.QuorumDecision;
import io.github.susshruthpothula.pulsevigil.quorum.VoteState;
import java.time.Instant;
import java.util.List;

public final class QuorumResponses {

    private QuorumResponses() {
    }

    public record QuorumPage(Instant evaluatedAt, List<String> regions, long evaluationIntervalMs,
                             List<MonitorQuorum> monitors, Long nextAfter) {

        public QuorumPage forGuest() {
            return new QuorumPage(evaluatedAt, regions, evaluationIntervalMs,
                    monitors.stream().map(MonitorQuorum::forGuest).toList(), nextAfter);
        }
    }

    public record MonitorQuorumResponse(Instant evaluatedAt, List<String> regions, long evaluationIntervalMs,
                                        MonitorQuorum monitor) {

        public MonitorQuorumResponse forGuest() {
            return new MonitorQuorumResponse(evaluatedAt, regions, evaluationIntervalMs, monitor.forGuest());
        }
    }

    public record MonitorQuorum(long monitorId, long windowMs, QuorumDecision.Verdict verdict, int upRegions,
                                int downRegions, int requiredRegions, List<RegionVote> votes,
                                QuorumSituation situation, IncidentRef incident, boolean inMaintenance,
                                Instant canReopenUntil) {

        MonitorQuorum forGuest() {
            return new MonitorQuorum(monitorId, windowMs, verdict, upRegions, downRegions, requiredRegions,
                    votes.stream().map(RegionVote::forGuest).toList(), situation, incident, inMaintenance,
                    canReopenUntil);
        }
    }

    public record RegionVote(String region, VoteState state, Instant checkedAt, CheckStatus status,
                             Integer responseTimeMs, Integer statusCode, String error) {

        RegionVote forGuest() {
            return new RegionVote(region, state, checkedAt, status, responseTimeMs, statusCode,
                    CheckErrors.forGuests(error, statusCode));
        }

        static RegionVote noData(String region) {
            return new RegionVote(region, VoteState.NO_DATA, null, null, null, null, null);
        }
    }

    public record IncidentRef(long id, Instant startedAt, Instant resolvedAt, boolean open) {

        static IncidentRef from(Incident incident) {
            return incident == null ? null : new IncidentRef(incident.getId(), incident.getStartedAt(),
                    incident.getResolvedAt(), incident.isOpen());
        }
    }
}
