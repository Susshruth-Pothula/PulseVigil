package io.github.susshruthpothula.pulsevigil.uptime;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** What the uptime endpoints return. Uptime is a percentage, null when there were no checks to count. */
public final class UptimeResponses {

    private UptimeResponses() {
    }

    /**
     * How maintenance was left out of a window. EXACT: every check inside a maintenance window was left out, and
     * nothing else. HOURLY_BEFORE_EXACT_FROM: exact from {@code exactFrom} on; before that the data comes from
     * hourly rollups, and every hour that overlaps a maintenance window is left out whole, so up to almost an
     * hour around each end of such a window is left out too.
     */
    public enum MaintenanceExclusion { EXACT, HOURLY_BEFORE_EXACT_FROM }

    public record WindowUptime(
            String window,
            Instant from,
            Instant to,
            BigDecimal uptime,
            long checks,
            long upChecks,
            MaintenanceExclusion maintenanceExclusion,
            Instant exactFrom
    ) {
    }

    public record RegionUptime(String region, BigDecimal uptime, long checks, long upChecks) {
    }

    /**
     * {@code errorBudgetRemaining} is a fraction: 1 untouched, 0 used up, below 0 overspent. The minutes are an
     * estimate: they count the window minus maintenance as checked time, while uptime itself counts checks.
     */
    public record Slo(
            BigDecimal target,
            String window,
            BigDecimal uptime,
            Boolean met,
            BigDecimal errorBudgetRemaining,
            BigDecimal allowedDowntimeMinutes,
            BigDecimal usedDowntimeMinutes
    ) {
    }

    public record MonitorUptime(long monitorId, List<WindowUptime> windows, List<RegionUptime> regions24h, Slo slo) {
    }

    public record MonitorRow(long monitorId, String name, BigDecimal uptime, long checks, long upChecks) {
    }

    public record AllMonitors(
            String window,
            Instant from,
            Instant to,
            MaintenanceExclusion maintenanceExclusion,
            Instant exactFrom,
            List<MonitorRow> monitors
    ) {
    }
}
