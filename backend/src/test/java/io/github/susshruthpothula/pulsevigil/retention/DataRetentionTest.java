package io.github.susshruthpothula.pulsevigil.retention;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.susshruthpothula.pulsevigil.check.CheckResult;
import io.github.susshruthpothula.pulsevigil.check.CheckResultRepository;
import io.github.susshruthpothula.pulsevigil.check.CheckStatus;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Runs the retention with a fixed "now" in the year 2000, so it only ever drops chunks from 2000 and before,
 * never real data in a local dev database. The background job is off in tests, nothing else drops chunks.
 */
@SpringBootTest
class DataRetentionTest {

    private static final Instant OLD = Instant.parse("2000-01-01T12:00:00Z");
    private static final Instant RECENT = Instant.parse("2000-01-18T12:00:00Z");

    @Autowired
    private DataRetention retention;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MonitorRepository monitors;

    @Autowired
    private CheckResultRepository results;

    private Monitor monitor;

    @BeforeEach
    void setUp() {
        monitor = monitors.save(new Monitor("Retention test", MonitorType.HTTP, "https://example.com", 60, 5000, null,
                true));
    }

    @AfterEach
    void tearDown() {
        monitors.deleteById(monitor.getId());
        refreshHourly();
    }

    @Test
    void rawResultsOlderThanSevenDaysAreDeleted() {
        result(OLD);
        result(RECENT);

        DataRetention.Dropped dropped = retention.dropOldData(Instant.parse("2000-01-20T00:00:00Z"));

        assertThat(dropped.rawChunks()).isPositive();
        assertThat(checkedAt()).containsExactly(RECENT);
    }

    @Test
    void hourlyRollupsOlderThanNinetyDaysAreDeleted() {
        result(OLD);
        refreshHourly();
        assertThat(hourlyRows()).isEqualTo(1);

        DataRetention.Dropped dropped = retention.dropOldData(Instant.parse("2000-07-01T00:00:00Z"));

        assertThat(dropped.hourlyChunks()).isPositive();
        assertThat(hourlyRows()).isZero();
    }

    @Test
    void hourlyRollupsYoungerThanNinetyDaysStay() {
        result(OLD);
        refreshHourly();

        // raw results from then are gone, their hourly rollup isn't
        retention.dropOldData(Instant.parse("2000-03-01T00:00:00Z"));

        assertThat(checkedAt()).isEmpty();
        assertThat(hourlyRows()).isEqualTo(1);
    }

    @Test
    void retentionShorterThanTheRefreshLookBackStopsStartup() {
        JdbcTemplate unused = mock(JdbcTemplate.class);

        assertThatThrownBy(() -> new DataRetention(unused, Duration.ofDays(2), Duration.ofDays(90)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("pulsevigil.retention.raw");
        assertThatThrownBy(() -> new DataRetention(unused, Duration.ofDays(7), Duration.ofDays(3)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("pulsevigil.retention.hourly");
        assertThatCode(() -> new DataRetention(unused, Duration.ofDays(3), Duration.ofDays(4)))
                .doesNotThrowAnyException();
    }

    @Test
    void aFailedRunIsLoggedAndTriedAgainLater() {
        DataRetention failing = mock(DataRetention.class);
        when(failing.dropOldData(any())).thenThrow(new IllegalStateException("database is down"));

        assertThatCode(() -> new DataRetentionJob(failing).run()).doesNotThrowAnyException();
    }

    private void result(Instant at) {
        results.save(new CheckResult(monitor.getId(), "eu", at, CheckStatus.UP, 100, 200, null));
    }

    private List<Instant> checkedAt() {
        return jdbc.query("SELECT checked_at FROM check_results WHERE monitor_id = ? ORDER BY checked_at",
                (rs, i) -> rs.getTimestamp(1).toInstant(), monitor.getId());
    }

    private int hourlyRows() {
        return jdbc.queryForObject("SELECT count(*) FROM check_results_hourly WHERE monitor_id = ?", Integer.class,
                monitor.getId());
    }

    private void refreshHourly() {
        jdbc.update("CALL refresh_continuous_aggregate('check_results_hourly', CAST(? AS timestamptz),"
                + " CAST(? AS timestamptz))", Timestamp.from(Instant.parse("2000-01-01T00:00:00Z")),
                Timestamp.from(Instant.parse("2000-01-02T00:00:00Z")));
    }
}
