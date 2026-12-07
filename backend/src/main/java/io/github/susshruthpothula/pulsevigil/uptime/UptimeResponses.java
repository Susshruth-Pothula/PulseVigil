package io.github.susshruthpothula.pulsevigil.uptime;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public final class UptimeResponses {

    private UptimeResponses() {
    }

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

    public record DayUptime(LocalDate date, BigDecimal uptime) {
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
