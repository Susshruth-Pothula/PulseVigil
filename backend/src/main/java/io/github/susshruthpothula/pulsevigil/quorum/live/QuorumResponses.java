package io.github.susshruthpothula.pulsevigil.quorum.live;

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
    }

    public record MonitorQuorumResponse(Instant evaluatedAt, List<String> regions, long evaluationIntervalMs,
                                        MonitorQuorum monitor) {
    }

    public record MonitorQuorum(long monitorId, long windowMs, QuorumDecision.Verdict verdict, int upRegions,
                                int downRegions, int requiredRegions, List<RegionVote> votes,
                                QuorumSituation situation, IncidentRef incident, boolean inMaintenance,
                                Instant canReopenUntil) {
    }

    public record RegionVote(String region, VoteState state, Instant checkedAt, CheckStatus status,
                             Integer responseTimeMs, Integer statusCode, String error) {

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
