package io.github.susshruthpothula.pulsevigil.quorum;

/**
 * What the regions agreed on, plus the counts behind it so the dashboard and incidents can show them.
 *
 * @param upRegions       regions whose latest result in the window is UP
 * @param downRegions     regions whose latest result in the window is DOWN
 * @param requiredRegions how many regions have to agree, a majority of the configured ones
 */
public record QuorumDecision(Verdict verdict, int upRegions, int downRegions, int requiredRegions) {

    public enum Verdict {
        /** a majority of the regions saw it up */
        UP,
        /** a majority of the regions saw it down, this is a confirmed outage */
        DOWN,
        /** not enough regions agree either way, e.g. one up, one down and one without a recent result */
        UNKNOWN
    }

    /** regions that have a result in the window */
    public int reportingRegions() {
        return upRegions + downRegions;
    }
}
