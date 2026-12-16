package io.github.susshruthpothula.pulsevigil.incident;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Repository
public class IncidentEventStore {

    private static final TypeReference<List<RecordedVote>> VOTES = new TypeReference<>() { };

    private static final String INSERT_SQL = """
            INSERT INTO incident_events (incident_id, kind, at, up_regions, down_regions, required_regions,
                                         window_ms, votes, actor)
            VALUES (?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?)
            """;

    private static final String NEWEST_SQL = """
            SELECT id, kind, at, up_regions, down_regions, required_regions, window_ms, votes, actor, backfilled
            FROM incident_events
            WHERE incident_id = ?
            ORDER BY at DESC, id DESC
            LIMIT ?
            """;

    private static final String SUMMARY_SQL = """
            SELECT count(*) AS total,
                   count(*) FILTER (WHERE kind = 'REOPENED') AS reopens,
                   coalesce(bool_or(backfilled), false) AS backfilled
            FROM incident_events
            WHERE incident_id = ?
            """;

    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    public IncidentEventStore(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void record(long incidentId, IncidentEventKind kind, Instant at, Integer upRegions, Integer downRegions,
                       Integer requiredRegions, Long windowMs, List<RecordedVote> votes, String actor) {
        jdbc.update(INSERT_SQL, incidentId, kind.name(), Timestamp.from(at), upRegions, downRegions, requiredRegions,
                windowMs, votes == null ? null : json.writeValueAsString(votes), actor);
    }

    public List<IncidentEventResponse> newest(long incidentId, int limit) {
        List<IncidentEventResponse> found = new ArrayList<>(jdbc.query(NEWEST_SQL, this::event, incidentId, limit));
        Collections.reverse(found);
        return found;
    }

    public Summary summary(long incidentId) {
        return jdbc.queryForObject(SUMMARY_SQL, (rs, row) -> new Summary(rs.getLong("total"), rs.getLong("reopens"),
                rs.getBoolean("backfilled")), incidentId);
    }

    private IncidentEventResponse event(ResultSet rs, int row) throws SQLException {
        String votes = rs.getString("votes");
        return new IncidentEventResponse(
                rs.getLong("id"),
                IncidentEventKind.valueOf(rs.getString("kind")),
                rs.getTimestamp("at").toInstant(),
                rs.getObject("up_regions", Integer.class),
                rs.getObject("down_regions", Integer.class),
                rs.getObject("required_regions", Integer.class),
                rs.getObject("window_ms", Long.class),
                votes == null ? null : json.readValue(votes, VOTES),
                rs.getString("actor"),
                rs.getBoolean("backfilled"));
    }

    public record Summary(long total, long reopens, boolean backfilled) {
    }
}
