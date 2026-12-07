package io.github.susshruthpothula.pulsevigil.status;

import io.github.susshruthpothula.pulsevigil.incident.Incident;
import io.github.susshruthpothula.pulsevigil.incident.IncidentRepository;
import io.github.susshruthpothula.pulsevigil.incident.IncidentService;
import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindow;
import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindowRepository;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.status.PublicStatus.Maintenance;
import io.github.susshruthpothula.pulsevigil.status.PublicStatus.Overall;
import io.github.susshruthpothula.pulsevigil.status.PublicStatus.PastIncident;
import io.github.susshruthpothula.pulsevigil.status.PublicStatus.Service;
import io.github.susshruthpothula.pulsevigil.status.PublicStatus.State;
import io.github.susshruthpothula.pulsevigil.uptime.UptimeResponses.DayUptime;
import io.github.susshruthpothula.pulsevigil.uptime.UptimeResponses.MonitorRow;
import io.github.susshruthpothula.pulsevigil.uptime.UptimeService;
import io.github.susshruthpothula.pulsevigil.uptime.UptimeWindow;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class PublicStatusBuilder {

    static final int DAYS = 90;
    static final Duration INCIDENT_HISTORY = Duration.ofDays(30);
    static final int MAX_INCIDENTS = 50;
    static final Duration MAINTENANCE_AHEAD = Duration.ofDays(7);

    private static final String NEWEST_SQL = """
            SELECT monitor_id, max(checked_at) AS newest FROM check_results
            WHERE checked_at > ? AND monitor_id IN (%s)
            GROUP BY monitor_id
            """;

    private final MonitorRepository monitors;
    private final IncidentRepository incidents;
    private final MaintenanceWindowRepository maintenance;
    private final UptimeService uptime;
    private final JdbcTemplate jdbc;
    private final String title;

    public PublicStatusBuilder(MonitorRepository monitors, IncidentRepository incidents,
                               MaintenanceWindowRepository maintenance, UptimeService uptime, JdbcTemplate jdbc,
                               @Value("${pulsevigil.status-page.title}") String title) {
        this.monitors = monitors;
        this.incidents = incidents;
        this.maintenance = maintenance;
        this.uptime = uptime;
        this.jdbc = jdbc;
        this.title = title;
    }

    @Transactional(readOnly = true)
    public PublicStatus build(Instant now) {
        List<Monitor> shown = monitors.findByOnStatusPageTrueAndEnabledTrueOrderByIdAsc();
        if (shown.isEmpty()) {
            return new PublicStatus(title, Overall.NONE, now, List.of(), List.of(), List.of());
        }
        Map<Long, Monitor> byId = new LinkedHashMap<>();
        shown.forEach(monitor -> byId.put(monitor.getId(), monitor));
        List<Long> ids = List.copyOf(byId.keySet());

        Set<Long> down = incidents.findByMonitorIdInAndResolvedAtIsNull(ids).stream()
                .map(Incident::getMonitorId).collect(Collectors.toSet());
        Set<Long> inMaintenance = new HashSet<>(maintenance.findMonitorIdsUnderMaintenance(now));
        Map<Long, Instant> newest = newestResults(shown, now);
        Map<Long, BigDecimal> uptime90d = new HashMap<>();
        for (MonitorRow row : uptime.forAll(UptimeWindow.QUARTER, now).monitors()) {
            uptime90d.put(row.monitorId(), row.uptime());
        }
        LocalDate firstDay = LocalDate.ofInstant(now, ZoneOffset.UTC).minusDays(DAYS - 1);
        Map<Long, List<DayUptime>> days = uptime.daily(ids, firstDay, now);

        List<Service> services = new ArrayList<>();
        for (Monitor monitor : shown) {
            Long id = monitor.getId();
            State state = state(down.contains(id), inMaintenance.contains(id), newest.get(id),
                    IncidentService.windowFor(monitor), now);
            services.add(new Service(monitor.getName(), state, uptime90d.get(id), days.getOrDefault(id, List.of())));
        }
        return new PublicStatus(title, overall(services.stream().map(Service::status).toList()), now, services,
                maintenance(byId, now), history(byId, now));
    }

    static State state(boolean down, boolean inMaintenance, Instant newest, Duration window, Instant now) {
        if (down) {
            return State.DOWN;
        }
        if (inMaintenance) {
            return State.MAINTENANCE;
        }
        if (newest == null || newest.isBefore(now.minus(window))) {
            return State.NO_DATA;
        }
        return State.OPERATIONAL;
    }

    static Overall overall(List<State> states) {
        int total = states.size();
        if (total == 0) {
            return Overall.NONE;
        }
        long down = states.stream().filter(state -> state == State.DOWN).count();
        long inMaintenance = states.stream().filter(state -> state == State.MAINTENANCE).count();
        long noData = states.stream().filter(state -> state == State.NO_DATA).count();
        if (down > 0 && down * 2 > total - inMaintenance) {
            return Overall.MAJOR_OUTAGE;
        }
        if (down > 0) {
            return Overall.PARTIAL_OUTAGE;
        }
        if (noData > 0) {
            return Overall.NO_DATA;
        }
        if (inMaintenance > 0) {
            return Overall.MAINTENANCE;
        }
        return Overall.OPERATIONAL;
    }

    private Map<Long, Instant> newestResults(List<Monitor> shown, Instant now) {
        Duration longest = shown.stream().map(IncidentService::windowFor).max(Duration::compareTo).orElseThrow();
        String sql = NEWEST_SQL.formatted(String.join(", ", Collections.nCopies(shown.size(), "?")));
        List<Object> args = new ArrayList<>();
        args.add(Timestamp.from(now.minus(longest)));
        shown.forEach(monitor -> args.add(monitor.getId()));
        Map<Long, Instant> newest = new HashMap<>();
        jdbc.query(sql, rs -> {
            newest.put(rs.getLong("monitor_id"), rs.getTimestamp("newest").toInstant());
        }, args.toArray());
        return newest;
    }

    private List<Maintenance> maintenance(Map<Long, Monitor> byId, Instant now) {
        List<Maintenance> windows = new ArrayList<>();
        for (MaintenanceWindow window : maintenance.findCurrentOrStartingFor(byId.keySet(), now,
                now.plus(MAINTENANCE_AHEAD))) {
            List<String> names = byId.keySet().stream()
                    .filter(window.getMonitorIds()::contains)
                    .map(id -> byId.get(id).getName())
                    .toList();
            if (!names.isEmpty()) {
                windows.add(new Maintenance(window.getTitle(), window.getStartsAt(), window.getEndsAt(), names));
            }
        }
        return windows;
    }

    private List<PastIncident> history(Map<Long, Monitor> byId, Instant now) {
        return incidents.findRecentForMonitors(byId.keySet(), now.minus(INCIDENT_HISTORY),
                        PageRequest.of(0, MAX_INCIDENTS)).stream()
                .map(incident -> new PastIncident(byId.get(incident.getMonitorId()).getName(),
                        incident.getStartedAt(), incident.getResolvedAt()))
                .toList();
    }
}
