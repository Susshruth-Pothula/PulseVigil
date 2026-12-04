package io.github.susshruthpothula.pulsevigil.retention;

import static io.github.susshruthpothula.pulsevigil.check.CheckStatus.DOWN;
import static io.github.susshruthpothula.pulsevigil.check.CheckStatus.UP;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.susshruthpothula.pulsevigil.check.CheckResult;
import io.github.susshruthpothula.pulsevigil.check.CheckResultRepository;
import io.github.susshruthpothula.pulsevigil.check.CheckStatus;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The rollups (V14) against the real Timescale. The results are from a day 4 to 6 days ago: older than both
 * refresh policies look back (2 and 3 days) and newer than raw results are kept (7 days, and the retention job
 * is off in tests). So no background job touches them, only the refreshes this test makes.
 */
@SpringBootTest
class CheckResultRollupTest {

    // a UTC day that started 5 to 6 days ago and ended 4 to 5 days ago
    private static final Instant DAY = Instant.now().minus(Duration.ofDays(5)).truncatedTo(ChronoUnit.DAYS);
    private static final Instant TEN = DAY.plus(Duration.ofHours(10));
    private static final Instant ELEVEN = DAY.plus(Duration.ofHours(11));

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MonitorRepository monitors;

    @Autowired
    private CheckResultRepository results;

    private Monitor monitor;

    record Row(Instant bucket, String region, long checks, long upChecks, Long sum, Integer min, Integer max) {
    }

    @BeforeEach
    void setUp() {
        monitor = monitors.save(new Monitor("Rollup test", MonitorType.HTTP, "https://example.com", 60, 5000, null,
                true));
    }

    @AfterEach
    void tearDown() {
        // the results go with the monitor, refreshing the day again takes them out of the rollups
        monitors.deleteById(monitor.getId());
        refreshDay();
    }

    @Test
    void hourlyRollupCountsPerMonitorRegionAndHour() {
        result("eu", TEN.plusSeconds(60), UP, 100);
        result("eu", TEN.plusSeconds(120), UP, 300);
        result("eu", TEN.plusSeconds(180), DOWN, 5000);
        result("us", TEN.plusSeconds(60), UP, 200);
        result("eu", ELEVEN.plusSeconds(60), UP, 50);

        refreshDay();

        assertThat(rows("check_results_hourly")).containsExactly(
                new Row(TEN, "eu", 3, 2, 400L, 100, 300),
                new Row(TEN, "us", 1, 1, 200L, 200, 200),
                new Row(ELEVEN, "eu", 1, 1, 50L, 50, 50));
    }

    // a DOWN check's time is how long it took to fail, so it isn't in the response times
    @Test
    void anHourWithOnlyDownChecksHasNoResponseTimes() {
        result("eu", TEN.plusSeconds(60), DOWN, 5000);
        result("eu", TEN.plusSeconds(120), DOWN, 5000);

        refreshDay();

        assertThat(rows("check_results_hourly")).containsExactly(new Row(TEN, "eu", 2, 0, null, null, null));
    }

    @Test
    void dailyRollupAddsUpTheHours() {
        result("eu", TEN.plusSeconds(60), UP, 100);
        result("eu", TEN.plusSeconds(120), UP, 300);
        result("eu", TEN.plusSeconds(180), DOWN, 5000);
        result("us", TEN.plusSeconds(60), UP, 200);
        result("eu", ELEVEN.plusSeconds(60), UP, 50);

        refreshDay();

        assertThat(rows("check_results_daily")).containsExactly(
                new Row(DAY, "eu", 4, 3, 450L, 50, 300),
                new Row(DAY, "us", 1, 1, 200L, 200, 200));
    }

    @Test
    void rollupsOutliveTheRawResultsAsLongAsNoRefreshReachesThem() {
        result("eu", TEN.plusSeconds(60), UP, 100);
        refreshDay();

        jdbc.update("DELETE FROM check_results WHERE monitor_id = ?", monitor.getId());
        // a refresh whose window doesn't reach the deleted results, like the policies' windows
        refresh("check_results_hourly", DAY.plus(Duration.ofDays(1)), DAY.plus(Duration.ofDays(2)));

        assertThat(rows("check_results_hourly")).containsExactly(new Row(TEN, "eu", 1, 1, 100L, 100, 100));
        assertThat(rows("check_results_daily")).hasSize(1);
    }

    // why each refresh window has to stay inside how long its source is kept (see V14 and DataRetention)
    @Test
    void aRefreshOverDeletedResultsDeletesTheirRollups() {
        result("eu", TEN.plusSeconds(60), UP, 100);
        refreshDay();

        jdbc.update("DELETE FROM check_results WHERE monitor_id = ?", monitor.getId());
        refreshDay();

        assertThat(rows("check_results_hourly")).isEmpty();
        assertThat(rows("check_results_daily")).isEmpty();
    }

    private void result(String region, Instant at, CheckStatus status, int responseTimeMs) {
        results.save(new CheckResult(monitor.getId(), region, at, status, responseTimeMs,
                status == UP ? 200 : null, status == DOWN ? "Connection refused" : null));
    }

    // hourly first, the daily rollup is built from it
    private void refreshDay() {
        refresh("check_results_hourly", DAY, DAY.plus(Duration.ofDays(1)));
        refresh("check_results_daily", DAY, DAY.plus(Duration.ofDays(1)));
    }

    // can't run inside a transaction, JdbcTemplate here has none
    private void refresh(String rollup, Instant from, Instant to) {
        jdbc.update("CALL refresh_continuous_aggregate(?::regclass, CAST(? AS timestamptz), CAST(? AS timestamptz))",
                rollup, Timestamp.from(from), Timestamp.from(to));
    }

    private List<Row> rows(String rollup) {
        return jdbc.query("SELECT bucket, region, checks, up_checks, up_response_time_sum, up_response_time_min,"
                        + " up_response_time_max FROM " + rollup + " WHERE monitor_id = ? ORDER BY bucket, region",
                (rs, i) -> new Row(rs.getTimestamp(1).toInstant(), rs.getString(2), rs.getLong(3), rs.getLong(4),
                        rs.getObject(5, Long.class), rs.getObject(6, Integer.class),
                        rs.getObject(7, Integer.class)),
                monitor.getId());
    }
}
