-- Hourly and daily rollups of check_results, so history outlives the raw results.
-- Raw results are kept 7 days and hourly rollups 90 days (deleted by DataRetentionJob, see application.yml),
-- daily rollups are kept indefinitely.
--
-- Runs outside a transaction (V14__add_check_result_rollups.sql.conf), because the backfill at the end can't run
-- inside one. Flyway doesn't record a failed run of such a script, it runs it again from the top on the next
-- start. So every statement here has to be safe to run twice.

-- Retention deletes whole chunks, so with 7-day chunks raw results would stay 7 to 14 days.
-- Only chunks created from now on get the new size.
SELECT set_chunk_time_interval('check_results', INTERVAL '1 day');

-- Per monitor and region. Response times are of UP checks only: a DOWN check's time is mostly how long it took
-- to fail (often the timeout). Sums, not averages, so hours add up into days: average = sum / up_checks.
-- materialized_only = false: queries also see the newest results the background refresh hasn't reached yet.
CREATE MATERIALIZED VIEW IF NOT EXISTS check_results_hourly
WITH (timescaledb.continuous, timescaledb.materialized_only = false) AS
SELECT time_bucket(INTERVAL '1 hour', checked_at)              AS bucket,
       monitor_id,
       region,
       count(*)                                                AS checks,
       count(*) FILTER (WHERE status = 'UP')                   AS up_checks,
       -- sum() of integers is a bigint, of bigints a numeric
       sum(response_time_ms) FILTER (WHERE status = 'UP')      AS up_response_time_sum,
       min(response_time_ms) FILTER (WHERE status = 'UP')      AS up_response_time_min,
       max(response_time_ms) FILTER (WHERE status = 'UP')      AS up_response_time_max
FROM check_results
GROUP BY time_bucket(INTERVAL '1 hour', checked_at), monitor_id, region
WITH NO DATA;

-- Built from the hourly rollup, days start at midnight UTC.
CREATE MATERIALIZED VIEW IF NOT EXISTS check_results_daily
WITH (timescaledb.continuous, timescaledb.materialized_only = false) AS
SELECT time_bucket(INTERVAL '1 day', bucket)                   AS bucket,
       monitor_id,
       region,
       sum(checks)::bigint                                     AS checks,
       sum(up_checks)::bigint                                  AS up_checks,
       sum(up_response_time_sum)::bigint                       AS up_response_time_sum,
       min(up_response_time_min)                               AS up_response_time_min,
       max(up_response_time_max)                               AS up_response_time_max
FROM check_results_hourly
GROUP BY time_bucket(INTERVAL '1 day', bucket), monitor_id, region
WITH NO DATA;

-- A refresh recalculates its whole window from the source. If the window reached data that retention already
-- deleted, those rollup rows would be deleted too. So each window stays well inside how long its source is kept:
-- hourly looks back 2 days (raw kept 7), daily looks back 3 days (hourly kept 90). DataRetention checks this.
SELECT add_continuous_aggregate_policy('check_results_hourly',
    start_offset      => INTERVAL '2 days',
    end_offset        => INTERVAL '1 hour',
    schedule_interval => INTERVAL '30 minutes',
    if_not_exists     => true);

SELECT add_continuous_aggregate_policy('check_results_daily',
    start_offset      => INTERVAL '3 days',
    end_offset        => INTERVAL '1 day',
    schedule_interval => INTERVAL '1 hour',
    if_not_exists     => true);

-- Backfill once: the policies only look back a few days, older results would never be rolled up.
-- Nothing has been deleted by retention yet at this point, so refreshing all of it is safe.
CALL refresh_continuous_aggregate('check_results_hourly', NULL, now() - INTERVAL '1 hour');
CALL refresh_continuous_aggregate('check_results_daily', NULL, now() - INTERVAL '1 day');
