package io.github.susshruthpothula.pulsevigil.uptime;

import java.time.Duration;
import java.util.Optional;

/** The periods uptime is reported for. 90 days is as long as hourly rollups are kept. */
public enum UptimeWindow {

    DAY("24h", Duration.ofDays(1)),
    WEEK("7d", Duration.ofDays(7)),
    MONTH("30d", Duration.ofDays(30)),
    QUARTER("90d", Duration.ofDays(90));

    private final String label;
    private final Duration length;

    UptimeWindow(String label, Duration length) {
        this.label = label;
        this.length = length;
    }

    public String label() {
        return label;
    }

    public Duration length() {
        return length;
    }

    public static Optional<UptimeWindow> fromLabel(String label) {
        for (UptimeWindow window : values()) {
            if (window.label.equalsIgnoreCase(label)) {
                return Optional.of(window);
            }
        }
        return Optional.empty();
    }
}
