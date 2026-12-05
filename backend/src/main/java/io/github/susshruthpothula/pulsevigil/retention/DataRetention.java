package io.github.susshruthpothula.pulsevigil.retention;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Deletes raw check results and hourly rollups that are older than they're kept for. Daily rollups are kept
 * indefinitely. Whole chunks are dropped (Timescale's drop_chunks), never single rows, so a chunk goes once all
 * of it is old enough.
 *
 * <p>The rollups' refresh policies (V14) look back 2 days for the hourly and 3 days for the daily rollup. A refresh
 * over data that's already deleted would delete those rollup rows too, so each source has to be kept longer than
 * that, with a day to spare. Shorter settings stop startup.
 */
@Service
public class DataRetention {

    private static final Logger log = LoggerFactory.getLogger(DataRetention.class);

    // the refresh look-backs in V14 plus a day
    static final Duration MIN_RAW = Duration.ofDays(3);
    static final Duration MIN_HOURLY = Duration.ofDays(4);

    public record Dropped(int rawChunks, int hourlyChunks) {
    }

    private final JdbcTemplate jdbc;
    private final Duration raw;
    private final Duration hourly;

    public DataRetention(JdbcTemplate jdbc,
                         @Value("${pulsevigil.retention.raw}") Duration raw,
                         @Value("${pulsevigil.retention.hourly}") Duration hourly) {
        if (raw.compareTo(MIN_RAW) < 0) {
            throw new IllegalStateException("pulsevigil.retention.raw must be at least " + MIN_RAW.toDays()
                    + " days, longer than the hourly rollup looks back, was " + raw);
        }
        if (hourly.compareTo(MIN_HOURLY) < 0) {
            throw new IllegalStateException("pulsevigil.retention.hourly must be at least " + MIN_HOURLY.toDays()
                    + " days, longer than the daily rollup looks back, was " + hourly);
        }
        this.jdbc = jdbc;
        this.raw = raw;
        this.hourly = hourly;
    }

    public Dropped dropOldData(Instant now) {
        int rawChunks = dropChunks("check_results", now.minus(raw));
        int hourlyChunks = dropChunks("check_results_hourly", now.minus(hourly));
        if (rawChunks + hourlyChunks > 0) {
            log.info("Deleted old data: {} chunks of check results older than {} days, {} of hourly rollups older "
                    + "than {} days", rawChunks, raw.toDays(), hourlyChunks, hourly.toDays());
        }
        return new Dropped(rawChunks, hourlyChunks);
    }

    /** How long raw check results are kept. Anything newer than this is complete, retention hasn't touched it. */
    public Duration raw() {
        return raw;
    }

    /** How long hourly rollups are kept. */
    public Duration hourly() {
        return hourly;
    }

    // drop_chunks returns one row per dropped chunk. The table name is one of the two above, never user input.
    private int dropChunks(String table, Instant olderThan) {
        return jdbc.queryForList("SELECT drop_chunks('" + table + "', older_than => CAST(? AS timestamptz))",
                String.class, Timestamp.from(olderThan)).size();
    }
}
