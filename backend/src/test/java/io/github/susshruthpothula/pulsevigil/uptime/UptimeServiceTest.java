package io.github.susshruthpothula.pulsevigil.uptime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import io.github.susshruthpothula.pulsevigil.common.NotFoundException;
import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindow;
import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindowRepository;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import io.github.susshruthpothula.pulsevigil.retention.DataRetention;
import io.github.susshruthpothula.pulsevigil.uptime.UptimeResponses.MaintenanceExclusion;
import io.github.susshruthpothula.pulsevigil.uptime.UptimeResponses.MonitorRow;
import io.github.susshruthpothula.pulsevigil.uptime.UptimeResponses.MonitorUptime;
import io.github.susshruthpothula.pulsevigil.uptime.UptimeResponses.RegionUptime;
import io.github.susshruthpothula.pulsevigil.uptime.UptimeResponses.Slo;
import io.github.susshruthpothula.pulsevigil.uptime.UptimeResponses.WindowUptime;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Against the real database, with "now" fixed in the year 2000: no background refresh or retention ever touches
 * these dates (retention is off in tests), the hourly rollups only change when this test refreshes them.
 * Raw results are kept 7 days and the SLO is 99.9% over 30 days, the defaults.
 */
@SpringBootTest
class UptimeServiceTest {

    private static final Instant NOW = Instant.parse("2000-03-01T12:30:00Z");
    // NOW minus 7 days, rounded down to the hour: raw results from here on, hourly rollups before
    private static final Instant BOUNDARY = Instant.parse("2000-02-23T12:00:00Z");
    // NOW minus 30 days is 12:30, so the 30-day window's hourly part starts at 12:00
    private static final Instant MONTH_HOUR = Instant.parse("2000-01-31T12:00:00Z");
    private static final BigDecimal MONTH_MINUTES = BigDecimal.valueOf(30 * 24 * 60);

    @Autowired
    private UptimeService service;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MonitorRepository monitors;

    @Autowired
    private MaintenanceWindowRepository maintenance;

    private Monitor monitor;
    private final List<Long> otherMonitors = new ArrayList<>();
    private final List<Long> windows = new ArrayList<>();

    @BeforeEach
    void setUp() {
        monitor = newMonitor("Uptime test");
    }

    @AfterEach
    void tearDown() {
        maintenance.deleteAllById(windows);
        otherMonitors.forEach(id -> {
            if (monitors.existsById(id)) {
                monitors.deleteById(id);
            }
        });
        monitors.deleteById(monitor.getId());
        // the results went with the monitors, this takes them out of the rollups too
        refreshHourly();
    }

    @Test
    void uptimeIsTheShareOfUpChecksFromAllRegions() {
        result(monitor, "eu", NOW.minusSeconds(3600), "UP");
        result(monitor, "eu", NOW.minusSeconds(7200), "UP");
        result(monitor, "eu", NOW.minusSeconds(10800), "UP");
        result(monitor, "us", NOW.minusSeconds(3600), "DOWN");

        MonitorUptime uptime = service.forMonitor(monitor.getId(), NOW);

        assertThat(window(uptime, "24h")).satisfies(day -> {
            assertThat(day.uptime()).isEqualByComparingTo("75.000");
            assertThat(day.checks()).isEqualTo(4);
            assertThat(day.upChecks()).isEqualTo(3);
            assertThat(day.from()).isEqualTo(NOW.minus(Duration.ofDays(1)));
            assertThat(day.to()).isEqualTo(NOW);
            assertThat(day.maintenanceExclusion()).isEqualTo(MaintenanceExclusion.EXACT);
        });
        assertThat(uptime.regions24h()).containsExactly(
                new RegionUptime("eu", new BigDecimal("100.000"), 3, 3),
                new RegionUptime("us", new BigDecimal("0.000"), 1, 0));
    }

    @Test
    void noChecksMeansNoUptimeRatherThanAHundredPercent() {
        MonitorUptime uptime = service.forMonitor(monitor.getId(), NOW);

        assertThat(uptime.windows()).extracting(WindowUptime::uptime).containsOnlyNulls();
        assertThat(uptime.slo().uptime()).isNull();
        assertThat(uptime.slo().met()).isNull();
        assertThat(uptime.slo().errorBudgetRemaining()).isNull();
        assertThat(uptime.slo().usedDowntimeMinutes()).isNull();
        assertThat(uptime.slo().allowedDowntimeMinutes()).isEqualByComparingTo("43.20");
    }

    // 99.9999% rounded to 3 decimals the usual way would show 100.000, as if nothing had failed
    @Test
    void oneFailureInManyIsNeverShownAsAHundred() {
        assertThat(new UptimeService.Counts(1_000_000, 999_999).percent()).isEqualByComparingTo("99.999");
        assertThat(new UptimeService.Counts(3, 2).percent()).isEqualByComparingTo("66.666");
        assertThat(new UptimeService.Counts(5, 5).percent()).isEqualByComparingTo("100.000");
        assertThat(new UptimeService.Counts(0, 0).percent()).isNull();
    }

    @Test
    void aCheckCountsInEveryWindowItFallsIn() {
        result(monitor, "eu", NOW.minusSeconds(3600), "UP");
        result(monitor, "eu", NOW.minus(Duration.ofHours(25)), "DOWN");

        MonitorUptime uptime = service.forMonitor(monitor.getId(), NOW);

        assertThat(window(uptime, "24h").checks()).isEqualTo(1);
        assertThat(window(uptime, "7d").checks()).isEqualTo(2);
        assertThat(window(uptime, "7d").uptime()).isEqualByComparingTo("50.000");
    }

    @Test
    void maintenanceLeavesOutExactlyTheChecksItCovers() {
        Instant start = NOW.minus(Duration.ofHours(2));
        window(start, start.plus(Duration.ofMinutes(10)));
        result(monitor, "eu", start.minusSeconds(1), "DOWN");
        result(monitor, "eu", start, "DOWN");
        result(monitor, "eu", start.plus(Duration.ofMinutes(5)), "DOWN");
        result(monitor, "eu", start.plus(Duration.ofMinutes(10)), "UP");

        WindowUptime day = window(service.forMonitor(monitor.getId(), NOW), "24h");

        // the one a second before the start and the one exactly at the end count
        assertThat(day.checks()).isEqualTo(2);
        assertThat(day.upChecks()).isEqualTo(1);
    }

    @Test
    void olderPartComesFromHourlyRollupsAndTheBoundaryIsntCountedTwice() {
        result(monitor, "eu", Instant.parse("2000-02-10T10:05:00Z"), "DOWN");
        result(monitor, "eu", BOUNDARY.minus(Duration.ofMinutes(30)), "UP");
        result(monitor, "eu", BOUNDARY.plus(Duration.ofMinutes(30)), "UP");
        refreshHourly();

        MonitorUptime uptime = service.forMonitor(monitor.getId(), NOW);

        assertThat(window(uptime, "30d")).satisfies(month -> {
            assertThat(month.checks()).isEqualTo(3);
            assertThat(month.upChecks()).isEqualTo(2);
            assertThat(month.uptime()).isEqualByComparingTo("66.666");
            assertThat(month.maintenanceExclusion()).isEqualTo(MaintenanceExclusion.HOURLY_BEFORE_EXACT_FROM);
            assertThat(month.exactFrom()).isEqualTo(BOUNDARY);
        });
        // 7 days start at 12:30, after the boundary, so that window is all raw and exact
        assertThat(window(uptime, "7d").checks()).isEqualTo(1);
        assertThat(window(uptime, "7d").maintenanceExclusion()).isEqualTo(MaintenanceExclusion.EXACT);
    }

    @Test
    void anOldMaintenanceWindowLeavesOutEveryHourItTouches() {
        window(Instant.parse("2000-02-10T10:50:00Z"), Instant.parse("2000-02-10T11:10:00Z"));
        result(monitor, "eu", Instant.parse("2000-02-10T09:30:00Z"), "DOWN");
        // outside the maintenance window, but in the hours it touches
        result(monitor, "eu", Instant.parse("2000-02-10T10:05:00Z"), "DOWN");
        result(monitor, "eu", Instant.parse("2000-02-10T11:40:00Z"), "DOWN");
        result(monitor, "eu", Instant.parse("2000-02-10T12:05:00Z"), "UP");
        refreshHourly();

        WindowUptime month = window(service.forMonitor(monitor.getId(), NOW), "30d");

        assertThat(month.checks()).isEqualTo(2);
        assertThat(month.upChecks()).isEqualTo(1);
    }

    @Test
    void theOldestHourOfTheWindowCountsWhole() {
        // before the window's start (12:30), but in its first hour
        result(monitor, "eu", MONTH_HOUR.plus(Duration.ofMinutes(10)), "DOWN");
        result(monitor, "eu", MONTH_HOUR.minus(Duration.ofMinutes(10)), "DOWN");
        refreshHourly();

        assertThat(window(service.forMonitor(monitor.getId(), NOW), "30d").checks()).isEqualTo(1);
    }

    @Test
    void sloMetWithHalfTheErrorBudgetLeft() {
        manyChecks(2000, 1);

        Slo slo = service.forMonitor(monitor.getId(), NOW).slo();

        assertThat(slo.target()).isEqualByComparingTo("99.9");
        assertThat(slo.window()).isEqualTo("30d");
        assertThat(slo.uptime()).isEqualByComparingTo("99.950");
        assertThat(slo.met()).isTrue();
        assertThat(slo.errorBudgetRemaining()).isEqualByComparingTo("0.5");
        assertThat(slo.allowedDowntimeMinutes()).isEqualByComparingTo("43.20");
        assertThat(slo.usedDowntimeMinutes()).isEqualByComparingTo("21.60");
    }

    @Test
    void exactlyOnTargetIsMet() {
        manyChecks(1000, 1);

        Slo slo = service.forMonitor(monitor.getId(), NOW).slo();

        assertThat(slo.uptime()).isEqualByComparingTo("99.900");
        assertThat(slo.met()).isTrue();
        assertThat(slo.errorBudgetRemaining()).isEqualByComparingTo("0");
    }

    @Test
    void anOverspentBudgetIsNegative() {
        manyChecks(1000, 2);

        Slo slo = service.forMonitor(monitor.getId(), NOW).slo();

        assertThat(slo.uptime()).isEqualByComparingTo("99.800");
        assertThat(slo.met()).isFalse();
        assertThat(slo.errorBudgetRemaining()).isEqualByComparingTo("-1");
        assertThat(slo.usedDowntimeMinutes()).isEqualByComparingTo("86.40");
    }

    @Test
    void maintenanceTimeIsntPartOfTheBudget() {
        // two overlapping recent windows, 1.5 days together, counted once
        window(NOW.minus(Duration.ofDays(3)), NOW.minus(Duration.ofDays(2)));
        window(NOW.minus(Duration.ofHours(60)), NOW.minus(Duration.ofHours(36)));
        // an old one of 20 minutes, which leaves out the two whole hours it touches
        window(Instant.parse("2000-02-10T10:50:00Z"), Instant.parse("2000-02-10T11:10:00Z"));

        BigDecimal counted = MONTH_MINUTES.subtract(BigDecimal.valueOf(36 * 60 + 120));
        assertThat(service.forMonitor(monitor.getId(), NOW).slo().allowedDowntimeMinutes())
                .isEqualByComparingTo(counted.multiply(new BigDecimal("0.001")));
    }

    @Test
    void listHasEveryMonitorOnceWithOneQueryForAll() {
        Monitor quiet = newMonitor("Uptime test quiet");
        result(monitor, "eu", NOW.minusSeconds(60), "UP");
        result(monitor, "us", NOW.minusSeconds(60), "DOWN");

        List<MonitorRow> rows = service.forAll(UptimeWindow.DAY, NOW).monitors();

        assertThat(rows).filteredOn(row -> row.monitorId() == monitor.getId()).singleElement()
                .satisfies(row -> {
                    assertThat(row.uptime()).isEqualByComparingTo("50.000");
                    assertThat(row.name()).isEqualTo("Uptime test");
                });
        assertThat(rows).filteredOn(row -> row.monitorId() == quiet.getId()).singleElement()
                .extracting(MonitorRow::uptime).isNull();
    }

    @Test
    void aDeletedMonitorsLeftoverRollupsArentListed() {
        Monitor gone = newMonitor("Uptime test gone");
        result(gone, "eu", Instant.parse("2000-02-10T10:05:00Z"), "UP");
        refreshHourly();
        monitors.deleteById(gone.getId());

        // its hourly rows are still there until the next refresh of that range
        assertThat(jdbc.queryForObject("SELECT count(*) FROM check_results_hourly WHERE monitor_id = ?",
                Integer.class, gone.getId())).isEqualTo(1);
        assertThat(service.forAll(UptimeWindow.MONTH, NOW).monitors()).extracting(MonitorRow::monitorId)
                .doesNotContain(gone.getId());
    }

    @Test
    void anUnknownMonitorIsNotFound() {
        assertThatThrownBy(() -> service.forMonitor(Long.MAX_VALUE, NOW))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void badSloSettingsStopStartup() {
        DataRetention retention = new DataRetention(mock(JdbcTemplate.class), Duration.ofDays(7), Duration.ofDays(90));
        MonitorRepository unused = mock(MonitorRepository.class);

        assertThatThrownBy(() -> new UptimeService(jdbc, unused, retention, new BigDecimal("100"),
                Duration.ofDays(30))).isInstanceOf(IllegalStateException.class).hasMessageContaining("target");
        assertThatThrownBy(() -> new UptimeService(jdbc, unused, retention, BigDecimal.ZERO, Duration.ofDays(30)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("target");
        assertThatThrownBy(() -> new UptimeService(jdbc, unused, retention, new BigDecimal("99.9"),
                Duration.ofDays(91))).isInstanceOf(IllegalStateException.class).hasMessageContaining("window");
        assertThatThrownBy(() -> new UptimeService(jdbc, unused, retention, new BigDecimal("99.9"),
                Duration.ofHours(12))).isInstanceOf(IllegalStateException.class).hasMessageContaining("window");
    }

    // in the last day, so they're raw and in every window
    private void manyChecks(int count, int down) {
        List<Object[]> rows = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            rows.add(row(monitor, "eu", NOW.minusSeconds(i * 30L), i <= down ? "DOWN" : "UP"));
        }
        insert(rows);
    }

    private Monitor newMonitor(String name) {
        Monitor saved = monitors.save(new Monitor(name, MonitorType.HTTP, "https://example.com", 60, 5000, null, true));
        if (monitor != null) {
            otherMonitors.add(saved.getId());
        }
        return saved;
    }

    private void window(Instant startsAt, Instant endsAt) {
        windows.add(maintenance.saveAndFlush(new MaintenanceWindow("Upgrade", startsAt, endsAt,
                List.of(monitor.getId()), "admin")).getId());
    }

    private void result(Monitor in, String region, Instant at, String status) {
        insert(List.<Object[]>of(row(in, region, at, status)));
    }

    private static Object[] row(Monitor in, String region, Instant at, String status) {
        return new Object[] {in.getId(), region, Timestamp.from(at), status};
    }

    private void insert(List<Object[]> rows) {
        jdbc.batchUpdate("INSERT INTO check_results (id, monitor_id, region, checked_at, status, response_time_ms)"
                + " VALUES (gen_random_uuid(), ?, ?, ?, ?, 100)", rows);
    }

    // the whole test period, hourly only: uptime doesn't read the daily rollups
    private void refreshHourly() {
        jdbc.update("CALL refresh_continuous_aggregate('check_results_hourly', CAST(? AS timestamptz),"
                + " CAST(? AS timestamptz))", Timestamp.from(Instant.parse("2000-01-01T00:00:00Z")),
                Timestamp.from(Instant.parse("2000-03-02T00:00:00Z")));
    }

    private static WindowUptime window(MonitorUptime uptime, String label) {
        return uptime.windows().stream().filter(window -> window.window().equals(label)).findFirst().orElseThrow();
    }
}
