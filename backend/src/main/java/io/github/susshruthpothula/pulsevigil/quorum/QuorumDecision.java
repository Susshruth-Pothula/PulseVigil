package io.github.susshruthpothula.pulsevigil.quorum;

public record QuorumDecision(Verdict verdict, int upRegions, int downRegions, int requiredRegions) {

    public enum Verdict {
        UP,
        DOWN,
        UNKNOWN
    }

    public int reportingRegions() {
        return upRegions + downRegions;
    }
}
