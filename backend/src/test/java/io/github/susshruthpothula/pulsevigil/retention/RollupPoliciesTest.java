package io.github.susshruthpothula.pulsevigil.retention;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/** What V14 set up in the database, and that it fits the retention settings. */
@SpringBootTest
class RollupPoliciesTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Value("${pulsevigil.retention.raw}")
    private Duration raw;

    @Value("${pulsevigil.retention.hourly}")
    private Duration hourly;

    @Test
    void hourlyRefreshLooksBackTwoDaysUpToAnHourAgoEveryHalfHour() {
        Map<String, Object> policy = refreshPolicy("check_results_hourly");

        assertThat(policy.get("start_offset")).isEqualTo(Duration.ofDays(2).toSeconds());
        assertThat(policy.get("end_offset")).isEqualTo(Duration.ofHours(1).toSeconds());
        assertThat(policy.get("schedule")).isEqualTo(Duration.ofMinutes(30).toSeconds());
    }

    @Test
    void dailyRefreshLooksBackThreeDaysUpToADayAgoEveryHour() {
        Map<String, Object> policy = refreshPolicy("check_results_daily");

        assertThat(policy.get("start_offset")).isEqualTo(Duration.ofDays(3).toSeconds());
        assertThat(policy.get("end_offset")).isEqualTo(Duration.ofDays(1).toSeconds());
        assertThat(policy.get("schedule")).isEqualTo(Duration.ofHours(1).toSeconds());
    }

    // A refresh over deleted data deletes its rollups, so each source is kept a day longer than the look-back.
    // Fails if a later migration widens a refresh window without raising the minimums in DataRetention.
    @Test
    void everyRefreshWindowStaysInsideHowLongItsSourceIsKept() {
        long hourlyLookBack = (long) refreshPolicy("check_results_hourly").get("start_offset");
        long dailyLookBack = (long) refreshPolicy("check_results_daily").get("start_offset");

        assertThat(Duration.ofSeconds(hourlyLookBack).plusDays(1)).isLessThanOrEqualTo(DataRetention.MIN_RAW);
        assertThat(Duration.ofSeconds(dailyLookBack).plusDays(1)).isLessThanOrEqualTo(DataRetention.MIN_HOURLY);
        assertThat(raw).isGreaterThanOrEqualTo(DataRetention.MIN_RAW);
        assertThat(hourly).isGreaterThanOrEqualTo(DataRetention.MIN_HOURLY);
    }

    @Test
    void theSettingsArePlansNumbers() {
        assertThat(raw).isEqualTo(Duration.ofDays(7));
        assertThat(hourly).isEqualTo(Duration.ofDays(90));
    }

    // deleting is the app's job (DataRetentionJob), so it can be switched off in tests
    @Test
    void noRetentionPolicyInsideTheDatabase() {
        Integer policies = jdbc.queryForObject(
                "SELECT count(*) FROM timescaledb_information.jobs WHERE proc_name = 'policy_retention'",
                Integer.class);

        assertThat(policies).isZero();
    }

    @Test
    void bothRollupsIncludeResultsTheRefreshHasntReachedYet() {
        assertThat(jdbc.queryForList("SELECT view_name FROM timescaledb_information.continuous_aggregates"
                + " WHERE NOT materialized_only ORDER BY view_name", String.class))
                .containsExactly("check_results_daily", "check_results_hourly");
    }

    @Test
    void newRawChunksCoverOneDay() {
        String interval = jdbc.queryForObject("SELECT time_interval::text FROM timescaledb_information.dimensions"
                + " WHERE hypertable_name = 'check_results'", String.class);

        assertThat(interval).isEqualTo("1 day");
    }

    private Map<String, Object> refreshPolicy(String rollup) {
        return jdbc.queryForMap("""
                SELECT EXTRACT(EPOCH FROM (j.config ->> 'start_offset')::interval)::bigint AS start_offset,
                       EXTRACT(EPOCH FROM (j.config ->> 'end_offset')::interval)::bigint   AS end_offset,
                       EXTRACT(EPOCH FROM j.schedule_interval)::bigint                    AS schedule
                FROM timescaledb_information.jobs j
                WHERE j.proc_name = 'policy_refresh_continuous_aggregate' AND j.hypertable_name = ?
                """, rollup);
    }
}
