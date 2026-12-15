package io.github.susshruthpothula.pulsevigil.quorum.live;

import io.github.susshruthpothula.pulsevigil.quorum.QuorumDecision;

public enum QuorumSituation {
    UP,
    NOT_ENOUGH_DATA,
    DOWN_INCIDENT_PENDING,
    DOWN_REOPEN_PENDING,
    DOWN_SUPPRESSED_BY_MAINTENANCE,
    INCIDENT_OPEN,
    UP_RESOLVE_PENDING,
    PAUSED;

    public static QuorumSituation of(boolean enabled, QuorumDecision.Verdict verdict, boolean incidentOpen,
                                     boolean inMaintenance, boolean canReopen) {
        if (!enabled) {
            return PAUSED;
        }
        return switch (verdict) {
            case DOWN -> {
                if (incidentOpen) {
                    yield INCIDENT_OPEN;
                }
                if (inMaintenance) {
                    yield DOWN_SUPPRESSED_BY_MAINTENANCE;
                }
                yield canReopen ? DOWN_REOPEN_PENDING : DOWN_INCIDENT_PENDING;
            }
            case UP -> incidentOpen ? UP_RESOLVE_PENDING : UP;
            case UNKNOWN -> incidentOpen ? INCIDENT_OPEN : NOT_ENOUGH_DATA;
        };
    }
}
