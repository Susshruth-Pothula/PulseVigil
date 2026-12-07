package io.github.susshruthpothula.pulsevigil.uptime;

import io.github.susshruthpothula.pulsevigil.common.NotFoundException;
import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindowRepository;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.retention.DataRetention;
import io.github.susshruthpothula.pulsevigil.uptime.UptimeResponses.AllMonitors;
import io.github.susshruthpothula.pulsevigil.uptime.UptimeResponses.DayUptime;
import io.github.susshruthpothula.pulsevigil.uptime.UptimeResponses.MaintenanceExclusion;
import io.github.susshruthpothula.pulsevigil.uptime.UptimeResponses.MonitorRow;
import io.github.susshruthpothula.pulsevigil.uptime.UptimeResponses.MonitorUptime;
import io.github.susshruthpothula.pulsevigil.uptime.UptimeResponses.RegionUptime;
import io.github.susshruthpothula.pulsevigil.uptime.UptimeResponses.Slo;
import io.github.susshruthpothula.pulsevigil.uptime.UptimeResponses.WindowUptime;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class UptimeService {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal SECONDS_PER_MINUTE = BigDecimal.valueOf(60);

    private static final String RAW_SQL = """
            SELECT %s AS key, count(*) AS checks, count(*) FILTER (WHERE r.status = 'UP') AS up_checks
            FROM check_results r
            WHERE r.checked_at >= ? AND r.checked_at < ? %s
              AND NOT EXISTS (SELECT 1 FROM maintenance_window_monitors mm
                              JOIN maintenance_windows mw ON mw.id = mm.window_id
                              WHERE mm.monitor_id = r.monitor_id AND %s)
            GROUP BY %s
            """;

    private static final String HOURLY_SQL = """
            SELECT h.monitor_id AS key, sum(h.checks) AS checks, sum(h.up_checks) AS up_checks
            FROM check_results_hourly h
            WHERE h.bucket >= ? AND h.bucket < ? %s
              AND NOT EXISTS (SELECT 1 FROM maintenance_window_monitors mm
                              JOIN maintenance_windows mw ON mw.id = mm.window_id
                              WHERE mm.monitor_id = h.monitor_id AND %s)
            GROUP BY h.monitor_id
            """;

    private static final String DAILY_SQL = """
            SELECT h.monitor_id AS monitor_id, CAST(h.bucket AT TIME ZONE 'UTC' AS date) AS day,
                   sum(h.checks) AS checks, sum(h.up_checks) AS up_checks
            FROM check_results_hourly h
            WHERE h.bucket >= ? AND h.bucket < ? AND h.monitor_id IN (%s)
              AND NOT EXISTS (SELECT 1 FROM maintenance_window_monitors mm
                              JOIN maintenance_windows mw ON mw.id = mm.window_id
                              WHERE mm.monitor_id = h.monitor_id AND %s)
            GROUP BY h.monitor_id, day
            """;

    private static final String WINDOWS_SQL = """
            SELECT mw.starts_at, mw.ends_at FROM maintenance_windows mw
            JOIN maintenance_window_monitors mm ON mm.window_id = mw.id
            WHERE mm.monitor_id = ? AND mw.starts_at < ? AND mw.ends_at > ?
            ORDER BY mw.starts_at
            """;

    record Counts(long checks, long upChecks) {
        static final Counts NONE = new Counts(0, 0);

        Counts plus(Counts other) {
            return new Counts(checks + other.checks, upChecks + other.upChecks);
        }

        BigDecimal percent() {
            return checks == 0 ? null : BigDecimal.valueOf(upChecks).multiply(HUNDRED)
                    .divide(BigDecimal.valueOf(checks), 3, RoundingMode.DOWN);
        }
    }

    record Range(Instant from, Instant to, Instant hourlyFrom, Instant rawFrom) {
        MaintenanceExclusion exclusion() {
            return hourlyFrom == null ? MaintenanceExclusion.EXACT : MaintenanceExclusion.HOURLY_BEFORE_EXACT_FROM;
        }
    }

    private final JdbcTemplate jdbc;
    private final MonitorRepository monitors;
    private final Duration raw;
    private final BigDecimal target;
    private final Duration sloWindow;

    public UptimeService(JdbcTemplate jdbc, MonitorRepository monitors, DataRetention retention,
                         @Value("${pulsevigil.slo.target}") BigDecimal target,
                         @Value("${pulsevigil.slo.window}") Duration sloWindow) {
        if (target.signum() <= 0 || target.compareTo(HUNDRED) >= 0) {
            throw new IllegalStateException("pulsevigil.slo.target must be a percentage above 0 and below 100, was "
                    + target);
        }
        if (sloWindow.compareTo(Duration.ofDays(1)) < 0 || sloWindow.compareTo(retention.hourly()) > 0) {
            throw new IllegalStateException("pulsevigil.slo.window must be at least a day and at most as long as "
                    + "hourly rollups are kept (" + retention.hourly().toDays() + " days), was " + sloWindow);
        }
        this.jdbc = jdbc;
        this.monitors = monitors;
        this.raw = retention.raw();
        this.target = target;
        this.sloWindow = sloWindow;
    }

    public MonitorUptime forMonitor(long monitorId, Instant now) {
        if (!monitors.existsById(monitorId)) {
            throw new NotFoundException("Monitor " + monitorId + " not found");
        }
        List<WindowUptime> windows = new ArrayList<>();
        for (UptimeWindow window : UptimeWindow.values()) {
            Range range = range(window.length(), now);
            Counts counts = countsByMonitor(range, monitorId).getOrDefault(monitorId, Counts.NONE);
            windows.add(new WindowUptime(window.label(), range.from(), range.to(), counts.percent(), counts.checks(),
                    counts.upChecks(), range.exclusion(), range.rawFrom()));
        }
        Range day = range(UptimeWindow.DAY.length(), now);
        List<RegionUptime> regions = new ArrayList<>();
        new TreeMap<>(raw(day.from(), day.to(), "r.region", monitorId)).forEach((region, counts) ->
                regions.add(new RegionUptime(region, counts.percent(), counts.checks(), counts.upChecks())));
        return new MonitorUptime(monitorId, windows, regions, slo(monitorId, now));
    }

    public AllMonitors forAll(UptimeWindow window, Instant now) {
        Range range = range(window.length(), now);
        Map<Long, Counts> counts = countsByMonitor(range, null);
        List<MonitorRow> rows = new ArrayList<>();
        for (Monitor monitor : monitors.findAllByOrderByIdAsc()) {
            Counts found = counts.getOrDefault(monitor.getId(), Counts.NONE);
            rows.add(new MonitorRow(monitor.getId(), monitor.getName(), found.percent(), found.checks(),
                    found.upChecks()));
        }
        return new AllMonitors(window.label(), range.from(), range.to(), range.exclusion(), range.rawFrom(), rows);
    }

    public Map<Long, List<DayUptime>> daily(List<Long> monitorIds, LocalDate firstDay, Instant now) {
        Map<Long, List<DayUptime>> result = new HashMap<>();
        if (monitorIds.isEmpty()) {
            return result;
        }
        String placeholders = String.join(", ", Collections.nCopies(monitorIds.size(), "?"));
        String sql = DAILY_SQL.formatted(placeholders, MaintenanceWindowRepository.OVERLAPS_HOUR_SQL);
        List<Object> args = new ArrayList<>();
        args.add(Timestamp.from(firstDay.atStartOfDay(ZoneOffset.UTC).toInstant()));
        args.add(Timestamp.from(now));
        args.addAll(monitorIds);
        Map<Long, Map<LocalDate, Counts>> found = new HashMap<>();
        jdbc.query(sql, rs -> {
            found.computeIfAbsent(rs.getLong("monitor_id"), id -> new HashMap<>())
                    .put(rs.getObject("day", LocalDate.class),
                            new Counts(rs.getLong("checks"), rs.getLong("up_checks")));
        }, args.toArray());
        LocalDate lastDay = LocalDate.ofInstant(now, ZoneOffset.UTC);
        for (Long id : monitorIds) {
            Map<LocalDate, Counts> days = found.getOrDefault(id, Map.of());
            List<DayUptime> list = new ArrayList<>();
            for (LocalDate day = firstDay; !day.isAfter(lastDay); day = day.plusDays(1)) {
                list.add(new DayUptime(day, days.getOrDefault(day, Counts.NONE).percent()));
            }
            result.put(id, list);
        }
        return result;
    }

    Range range(Duration length, Instant now) {
        Instant from = now.minus(length);
        Instant boundary = now.minus(raw).truncatedTo(ChronoUnit.HOURS);
        if (!from.isBefore(boundary)) {
            return new Range(from, now, null, from);
        }
        return new Range(from, now, from.truncatedTo(ChronoUnit.HOURS), boundary);
    }

    private Slo slo(long monitorId, Instant now) {
        Range range = range(sloWindow, now);
        Counts counts = countsByMonitor(range, monitorId).getOrDefault(monitorId, Counts.NONE);
        Duration counted = Duration.between(range.from(), range.to()).minus(maintenanceTime(monitorId, range));
        BigDecimal countedMinutes = BigDecimal.valueOf(counted.toSeconds())
                .divide(SECONDS_PER_MINUTE, MathContext.DECIMAL64);
        BigDecimal budget = BigDecimal.ONE.subtract(target.divide(HUNDRED, MathContext.DECIMAL64));
        BigDecimal allowed = budget.multiply(countedMinutes).setScale(2, RoundingMode.HALF_UP);
        String window = sloWindow.toDays() + "d";
        if (counts.checks() == 0) {
            return new Slo(target, window, null, null, null, allowed, null);
        }
        BigDecimal down = BigDecimal.valueOf(counts.checks() - counts.upChecks())
                .divide(BigDecimal.valueOf(counts.checks()), MathContext.DECIMAL64);
        boolean met = BigDecimal.valueOf(counts.upChecks()).multiply(HUNDRED)
                .compareTo(target.multiply(BigDecimal.valueOf(counts.checks()))) >= 0;
        BigDecimal remaining = BigDecimal.ONE.subtract(down.divide(budget, MathContext.DECIMAL64))
                .setScale(4, RoundingMode.HALF_UP);
        BigDecimal used = down.multiply(countedMinutes).setScale(2, RoundingMode.HALF_UP);
        return new Slo(target, window, counts.percent(), met, remaining, allowed, used);
    }

    private Duration maintenanceTime(long monitorId, Range range) {
        Instant start = range.hourlyFrom() != null ? range.hourlyFrom() : range.from();
        List<Instant[]> windows = jdbc.query(WINDOWS_SQL,
                (rs, i) -> new Instant[] {rs.getTimestamp(1).toInstant(), rs.getTimestamp(2).toInstant()},
                monitorId, Timestamp.from(range.to()), Timestamp.from(start));
        List<Instant[]> excluded = new ArrayList<>();
        for (Instant[] window : windows) {
            excluded.add(clip(window[0], window[1], range.rawFrom(), range.to()));
            if (range.hourlyFrom() != null) {
                Instant hour = later(window[0], range.hourlyFrom()).truncatedTo(ChronoUnit.HOURS);
                while (hour.isBefore(window[1]) && hour.isBefore(range.rawFrom())) {
                    Instant next = hour.plus(Duration.ofHours(1));
                    excluded.add(clip(hour, next, range.from(), range.rawFrom()));
                    hour = next;
                }
            }
        }
        return unionLength(excluded);
    }

    private static Instant[] clip(Instant start, Instant end, Instant from, Instant to) {
        Instant clippedStart = later(start, from);
        Instant clippedEnd = end.isBefore(to) ? end : to;
        return clippedEnd.isAfter(clippedStart) ? new Instant[] {clippedStart, clippedEnd} : null;
    }

    private static Instant later(Instant a, Instant b) {
        return a.isAfter(b) ? a : b;
    }

    private static Duration unionLength(List<Instant[]> intervals) {
        List<Instant[]> sorted = intervals.stream().filter(interval -> interval != null)
                .sorted((a, b) -> a[0].compareTo(b[0])).toList();
        Duration total = Duration.ZERO;
        Instant start = null;
        Instant end = null;
        for (Instant[] interval : sorted) {
            if (end == null || interval[0].isAfter(end)) {
                if (end != null) {
                    total = total.plus(Duration.between(start, end));
                }
                start = interval[0];
                end = interval[1];
            } else if (interval[1].isAfter(end)) {
                end = interval[1];
            }
        }
        return end == null ? total : total.plus(Duration.between(start, end));
    }

    private Map<Long, Counts> countsByMonitor(Range range, Long monitorId) {
        Map<Long, Counts> total = new HashMap<>();
        if (range.hourlyFrom() != null) {
            hourly(range.hourlyFrom(), range.rawFrom(), monitorId)
                    .forEach((id, counts) -> total.merge(Long.valueOf(id), counts, Counts::plus));
        }
        raw(range.rawFrom(), range.to(), "r.monitor_id", monitorId)
                .forEach((id, counts) -> total.merge(Long.valueOf(id), counts, Counts::plus));
        return total;
    }

    private Map<String, Counts> raw(Instant from, Instant to, String groupBy, Long monitorId) {
        String sql = RAW_SQL.formatted(groupBy, monitorId == null ? "" : "AND r.monitor_id = ?",
                MaintenanceWindowRepository.COVERS_CHECK_SQL, groupBy);
        return query(sql, from, to, monitorId);
    }

    private Map<String, Counts> hourly(Instant from, Instant to, Long monitorId) {
        String sql = HOURLY_SQL.formatted(monitorId == null ? "" : "AND h.monitor_id = ?",
                MaintenanceWindowRepository.OVERLAPS_HOUR_SQL);
        return query(sql, from, to, monitorId);
    }

    private Map<String, Counts> query(String sql, Instant from, Instant to, Long monitorId) {
        List<Object> args = new ArrayList<>(Arrays.asList(Timestamp.from(from), Timestamp.from(to)));
        if (monitorId != null) {
            args.add(monitorId);
        }
        Map<String, Counts> found = new HashMap<>();
        jdbc.query(sql, rs -> {
            found.put(rs.getString("key"), new Counts(rs.getLong("checks"), rs.getLong("up_checks")));
        }, args.toArray());
        return found;
    }
}
