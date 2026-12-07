package io.github.susshruthpothula.pulsevigil.status;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import io.github.susshruthpothula.pulsevigil.incident.Incident;
import io.github.susshruthpothula.pulsevigil.incident.IncidentRepository;
import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindow;
import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindowRepository;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import io.github.susshruthpothula.pulsevigil.status.PublicStatus.Maintenance;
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
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
class PublicStatusBuilderTest {

    private static final Instant NOW = Instant.parse("2000-02-15T12:00:00Z");
    private static final String PREFIX = "zz-status ";

    @Autowired
    private PublicStatusBuilder builder;

    @Autowired
    private MonitorRepository monitors;

    @Autowired
    private IncidentRepository incidents;

    @Autowired
    private MaintenanceWindowRepository maintenance;

    @Autowired
    private UptimeService uptime;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JsonMapper jsonMapper;

    private final List<Long> windows = new ArrayList<>();
    private Monitor publicA;
    private Monitor publicB;
    private Monitor hidden;
    private Monitor paused;

    @BeforeEach
    void setUp() {
        publicA = monitor("A", true, true);
        publicB = monitor("B", true, true);
        hidden = new Monitor(PREFIX + "private", MonitorType.HTTP, "https://secret-internal.example/health", 60, 5000,
                null, true);
        hidden = monitors.save(hidden);
        paused = monitor("paused", true, false);
    }

    @AfterEach
    void tearDown() {
        maintenance.deleteAllById(windows);
        monitors.findAll().stream().filter(monitor -> monitor.getName().startsWith(PREFIX))
                .forEach(monitors::delete);
        refreshHourly();
    }

    @Test
    void listsOnlyPublicMonitorsThatAreRunning() {
        assertThat(ours(builder.build(NOW))).extracting(Service::name)
                .containsExactly(PREFIX + "A", PREFIX + "B");
    }

    @Test
    void statusComesFromIncidentsMaintenanceAndRecentResults() {
        Monitor up = monitor("up", true, true);
        Monitor stale = monitor("stale", true, true);
        Monitor both = monitor("down in maintenance", true, true);
        insert(publicA, NOW.minusSeconds(30), "UP");
        insert(publicB, NOW.minusSeconds(30), "UP");
        insert(up, NOW.minusSeconds(30), "UP");
        insert(stale, NOW.minusSeconds(600), "UP");
        incidents.save(new Incident(publicA.getId(), NOW.minusSeconds(300), 2, 2, "Connection refused"));
        incidents.save(new Incident(both.getId(), NOW.minusSeconds(300), 2, 2, "Connection refused"));
        window("Upgrade", NOW.minusSeconds(600), NOW.plusSeconds(600), publicB, both);

        List<Service> shown = ours(builder.build(NOW));

        assertThat(shown).extracting(Service::name, Service::status).containsExactly(
                tuple(PREFIX + "A", State.DOWN),
                tuple(PREFIX + "B", State.MAINTENANCE),
                tuple(PREFIX + "up", State.OPERATIONAL),
                tuple(PREFIX + "stale", State.NO_DATA),
                tuple(PREFIX + "down in maintenance", State.DOWN));
    }

    @Test
    void onlyMaintenanceOfPublicMonitorsIsShown() {
        window("Private only", NOW.minusSeconds(60), NOW.plusSeconds(600), hidden);
        window("Paused only", NOW.minusSeconds(60), NOW.plusSeconds(600), paused);
        window("Mixed", NOW.minusSeconds(60), NOW.plusSeconds(600), publicA, hidden, paused);
        window("Ended", NOW.minusSeconds(600), NOW.minusSeconds(60), publicA);
        window("In six days", NOW.plus(Duration.ofDays(6)), NOW.plus(Duration.ofDays(6)).plusSeconds(600), publicB);
        window("In eight days", NOW.plus(Duration.ofDays(8)), NOW.plus(Duration.ofDays(8)).plusSeconds(600), publicB);

        List<Maintenance> shown = builder.build(NOW).maintenance();

        assertThat(shown).extracting(Maintenance::title).containsExactly("Mixed", "In six days");
        assertThat(shown.get(0).monitors()).containsExactly(PREFIX + "A");
        assertThat(shown.get(1).monitors()).containsExactly(PREFIX + "B");
    }

    @Test
    void incidentHistoryCoversThePublicMonitorsForThirtyDays() {
        incidents.save(resolved(publicA, NOW.minus(Duration.ofDays(10))));
        incidents.save(resolved(publicA, NOW.minus(Duration.ofDays(40))));
        incidents.save(new Incident(publicB.getId(), NOW.minus(Duration.ofDays(40)), 2, 2, "still down"));
        incidents.save(resolved(hidden, NOW.minus(Duration.ofDays(1))));
        incidents.save(resolved(paused, NOW.minus(Duration.ofDays(1))));

        List<PastIncident> shown = builder.build(NOW).incidents();

        assertThat(shown).extracting(PastIncident::monitor).containsExactly(PREFIX + "A", PREFIX + "B");
        assertThat(shown.get(0).resolvedAt()).isNotNull();
        assertThat(shown.get(1).resolvedAt()).isNull();
    }

    @Test
    void atMostFiftyIncidentsNewestFirst() {
        for (int i = 0; i < 55; i++) {
            incidents.save(resolved(publicA, NOW.minus(Duration.ofHours(i + 1))));
        }

        List<PastIncident> shown = builder.build(NOW).incidents();

        assertThat(shown).hasSize(PublicStatusBuilder.MAX_INCIDENTS);
        assertThat(shown.get(0).startedAt()).isEqualTo(NOW.minus(Duration.ofHours(1)));
    }

    @Test
    void ninetyDailyBarsWithMaintenanceHoursLeftOut() {
        Instant twoDaysAgo = NOW.minus(Duration.ofDays(2));
        insert(publicA, twoDaysAgo, "UP");
        insert(publicA, twoDaysAgo.plusSeconds(60), "UP");
        insert(publicA, twoDaysAgo.plusSeconds(120), "UP");
        insert(publicA, twoDaysAgo.plusSeconds(180), "DOWN");
        Instant yesterday = NOW.minus(Duration.ofDays(1));
        insert(publicA, yesterday, "UP");
        insert(publicA, yesterday.plus(Duration.ofHours(3)), "DOWN");
        window("Night work", yesterday.plus(Duration.ofHours(3)), yesterday.plus(Duration.ofHours(3)).plusSeconds(600),
                publicA);
        refreshHourly();

        List<DayUptime> days = service(builder.build(NOW), "A").days();

        LocalDate today = LocalDate.ofInstant(NOW, ZoneOffset.UTC);
        assertThat(days).hasSize(PublicStatusBuilder.DAYS);
        assertThat(days.get(0).date()).isEqualTo(today.minusDays(89));
        assertThat(days.get(89).date()).isEqualTo(today);
        assertThat(day(days, today.minusDays(2)).uptime()).isEqualByComparingTo("75.000");
        assertThat(day(days, today.minusDays(1)).uptime()).isEqualByComparingTo("100.000");
        assertThat(day(days, today.minusDays(3)).uptime()).isNull();
    }

    @Test
    void ninetyDayUptimeIsTheSameAsTheDashboards() {
        insert(publicA, NOW.minus(Duration.ofDays(20)), "UP");
        insert(publicA, NOW.minus(Duration.ofDays(20)).plusSeconds(60), "DOWN");
        insert(publicA, NOW.minusSeconds(30), "UP");
        refreshHourly();

        BigDecimal dashboard = uptime.forAll(UptimeWindow.QUARTER, NOW).monitors().stream()
                .filter(row -> row.monitorId() == publicA.getId()).map(MonitorRow::uptime).findFirst().orElseThrow();

        assertThat(service(builder.build(NOW), "A").uptime90d()).isEqualByComparingTo(dashboard);
        assertThat(dashboard).isEqualByComparingTo("66.666");
    }

    @Test
    void nothingPrivateEndsUpInTheResponse() throws Exception {
        insert(publicA, NOW.minusSeconds(30), "UP");
        insert(hidden, NOW.minusSeconds(30), "DOWN");
        Incident incident = new Incident(publicA.getId(), NOW.minusSeconds(300), 2, 2, "timeout at 10.0.0.5:8443");
        incident.acknowledge("zz-secret-admin", NOW.minusSeconds(200));
        incidents.save(incident);
        incidents.save(resolved(hidden, NOW.minus(Duration.ofDays(1))));
        MaintenanceWindow mixed = new MaintenanceWindow("Moving the DB", NOW.minusSeconds(60), NOW.plusSeconds(600),
                List.of(publicA.getId(), hidden.getId()), "zz-window-author");
        windows.add(maintenance.save(mixed).getId());
        window("Secret private work", NOW.minusSeconds(60), NOW.plusSeconds(600), hidden);
        refreshHourly();

        String json = jsonMapper.writeValueAsString(builder.build(NOW));

        assertThat(json).contains(PREFIX + "A", "Moving the DB")
                .doesNotContain(PREFIX + "private", "secret-internal", "10.0.0.5", "zz-secret-admin",
                        "zz-window-author", "Secret private work", PREFIX + "paused", "https://", "eu-", "local")
                .doesNotContain("\"id\"", "\"monitorId\"", "\"incidentId\"", "\"target\"", "\"cause\"",
                        "\"acknowledgedBy\"", "\"createdBy\"", "\"region\"", "\"error\"");
    }

    @Test
    void aMonitorMadePrivateCanStayVisibleUntilTheCacheExpires() {
        PublicStatusServiceTest.MutableClock clock = new PublicStatusServiceTest.MutableClock(NOW);
        PublicStatusService service = new PublicStatusService(builder, Duration.ofSeconds(30), clock);
        assertThat(ours(service.current())).extracting(Service::name).contains(PREFIX + "A");

        publicA.showOnStatusPage(false);
        monitors.save(publicA);
        clock.advance(Duration.ofSeconds(29));
        assertThat(ours(service.current())).extracting(Service::name).contains(PREFIX + "A");

        clock.advance(Duration.ofSeconds(1));
        assertThat(ours(service.current())).extracting(Service::name).doesNotContain(PREFIX + "A");
    }

    private Monitor monitor(String name, boolean onStatusPage, boolean enabled) {
        Monitor monitor = new Monitor(PREFIX + name, MonitorType.HTTP, "https://" + name.replace(' ', '-')
                + ".example.com", 60, 5000, null, enabled);
        monitor.showOnStatusPage(onStatusPage);
        return monitors.save(monitor);
    }

    private void window(String title, Instant startsAt, Instant endsAt, Monitor... in) {
        List<Long> ids = Arrays.stream(in).map(Monitor::getId).toList();
        windows.add(maintenance.save(new MaintenanceWindow(title, startsAt, endsAt, ids, "zz-tester")).getId());
    }

    private Incident resolved(Monitor monitor, Instant startedAt) {
        Incident incident = new Incident(monitor.getId(), startedAt, 2, 2, "Connection refused");
        incident.resolve(startedAt.plusSeconds(600));
        return incident;
    }

    private void insert(Monitor monitor, Instant at, String status) {
        jdbc.update("INSERT INTO check_results (id, monitor_id, region, checked_at, status, response_time_ms)"
                + " VALUES (gen_random_uuid(), ?, 'local', ?, ?, 100)", monitor.getId(), Timestamp.from(at), status);
    }

    private void refreshHourly() {
        jdbc.update("CALL refresh_continuous_aggregate('check_results_hourly', CAST(? AS timestamptz),"
                + " CAST(? AS timestamptz))", Timestamp.from(Instant.parse("1999-10-01T00:00:00Z")),
                Timestamp.from(Instant.parse("2000-03-02T00:00:00Z")));
    }

    private static List<Service> ours(PublicStatus status) {
        return status.monitors().stream().filter(service -> service.name().startsWith(PREFIX)).toList();
    }

    private static Service service(PublicStatus status, String name) {
        return status.monitors().stream().filter(service -> service.name().equals(PREFIX + name)).findFirst()
                .orElseThrow();
    }

    private static DayUptime day(List<DayUptime> days, LocalDate date) {
        return days.stream().filter(day -> day.date().equals(date)).findFirst().orElseThrow();
    }
}
