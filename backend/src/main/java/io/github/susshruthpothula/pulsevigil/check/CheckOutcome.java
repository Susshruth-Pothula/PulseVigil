package io.github.susshruthpothula.pulsevigil.check;

public record CheckOutcome(CheckStatus status, int responseTimeMs, Integer statusCode, String error) {

    public static CheckOutcome up(int responseTimeMs, Integer statusCode) {
        return new CheckOutcome(CheckStatus.UP, responseTimeMs, statusCode, null);
    }

    public static CheckOutcome down(int responseTimeMs, Integer statusCode, String error) {
        return new CheckOutcome(CheckStatus.DOWN, responseTimeMs, statusCode, error);
    }
}
