package io.github.susshruthpothula.pulsevigil.incident;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(properties = "pulsevigil.regions=eu-test,us-test,ap-test")
class IncidentEventsSchemaTest {

    private static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");
    private static final Path MIGRATION = Path.of("src/main/resources/db/migration/V16__create_incident_events.sql");
    private static final String VOTE = """
            {"region": "eu-test", "state": "DOWN", "checkedAt": "2026-11-30T11:59:50Z", "status": "DOWN"}""";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private IncidentRepository incidents;

    @Autowired
    private MonitorRepository monitors;

    @Autowired
    private TransactionTemplate transactions;

    private Monitor monitor;
    private long incidentId;

    @BeforeEach
    void setUp() {
        monitor = monitors.save(new Monitor("Example", MonitorType.HTTP, "https://example.com", 60, 5000, null, true));
        incidentId = incidents.saveAndFlush(new Incident(monitor.getId(), NOW, 2, 2, null)).getId();
    }

    @AfterEach
    void tearDown() {
        monitors.deleteById(monitor.getId());
    }

    @Test
    void aValidSnapshotIsAccepted() {
        insert("OPENED", "[" + VOTE + ", {\"region\": \"ap-test\", \"state\": \"NO_DATA\"}]", null, false);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM incident_events WHERE incident_id = ?", Long.class,
                incidentId)).isEqualTo(1);
    }

    @Test
    void anUnknownKindIsRejected() {
        assertRejected(() -> insert("FIXED", null, null, false));
    }

    @Test
    void votesMustBeAnArray() {
        assertRejected(() -> insert("OPENED", VOTE, null, false));
    }

    @Test
    void everyVoteNeedsARegionAndAKnownState() {
        assertRejected(() -> insert("OPENED", "[{\"region\": \"eu-test\"}]", null, false));
        assertRejected(() -> insert("OPENED", "[{\"region\": \"eu-test\", \"state\": \"MAYBE\"}]", null, false));
        assertRejected(() -> insert("OPENED", "[{\"region\": \"eu-test\", \"state\": 1}]", null, false));
        assertRejected(() -> insert("OPENED", "[{\"state\": \"UP\"}]", null, false));
        assertRejected(() -> insert("OPENED", "[\"UP\"]", null, false));
    }

    @Test
    void onlyAcknowledgementsHaveAnActor() {
        assertRejected(() -> insert("ACKNOWLEDGED", null, null, false));
        assertRejected(() -> insert("OPENED", null, "admin", false));
    }

    @Test
    void anIncidentHasAtMostOneAcknowledgement() {
        insert("ACKNOWLEDGED", null, "admin", false);

        assertRejected(() -> insert("ACKNOWLEDGED", null, "someone-else", false));
    }

    @Test
    void backfilledStepsCantCarryRegionalEvidence() {
        assertRejected(() -> insert("OPENED", "[" + VOTE + "]", null, true));
        assertRejected(() -> jdbc.update("""
                INSERT INTO incident_events (incident_id, kind, at, up_regions, backfilled)
                VALUES (?, 'OPENED', ?, 1, true)
                """, incidentId, Timestamp.from(NOW)));
    }

    @Test
    void deletingTheIncidentDeletesItsSteps() {
        insert("OPENED", null, null, false);

        incidents.deleteById(incidentId);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM incident_events WHERE incident_id = ?", Long.class,
                incidentId)).isZero();
    }

    @Test
    void backfillRebuildsOnlyWhatTheIncidentRowKnows() throws Exception {
        List<String> backfill = Arrays.stream(Files.readString(MIGRATION).split(";"))
                .map(String::strip)
                .filter(statement -> statement.startsWith("INSERT INTO incident_events"))
                .toList();
        assertThat(backfill).hasSize(3);

        transactions.executeWithoutResult(status -> {
            Incident resolved = new Incident(monitor.getId(), NOW.minusSeconds(600), 2, 2, null);
            resolved.resolve(NOW.minusSeconds(300));
            long resolvedId = incidents.saveAndFlush(resolved).getId();
            Incident reopened = new Incident(monitor.getId(), NOW.minusSeconds(900), 3, 2, null);
            reopened.resolve(NOW.minusSeconds(800));
            reopened.reopen(NOW.minusSeconds(790), 2, 2, null);
            reopened.acknowledge("api-key:pv_abc12345", NOW.minusSeconds(780));
            reopened.resolve(NOW.minusSeconds(700));
            long reopenedId = incidents.saveAndFlush(reopened).getId();
            jdbc.update("DELETE FROM incident_events");

            backfill.forEach(jdbc::update);

            assertThat(rows(incidentId)).containsExactly(
                    tuple("OPENED", NOW, 2, 2, null, true));
            assertThat(rows(resolvedId)).containsExactly(
                    tuple("OPENED", NOW.minusSeconds(600), 2, 2, null, true),
                    tuple("RESOLVED", NOW.minusSeconds(300), null, null, null, true));
            assertThat(rows(reopenedId)).containsExactly(
                    tuple("OPENED", NOW.minusSeconds(900), null, null, null, true),
                    tuple("ACKNOWLEDGED", NOW.minusSeconds(780), null, null, "api-key:pv_abc12345", true),
                    tuple("RESOLVED", NOW.minusSeconds(700), null, null, null, true));
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM incident_events
                    WHERE incident_id IN (?, ?, ?)
                      AND (votes IS NOT NULL OR up_regions IS NOT NULL OR window_ms IS NOT NULL)
                    """, Long.class, incidentId, resolvedId, reopenedId)).isZero();
            status.setRollbackOnly();
        });
    }

    private List<Tuple> rows(long id) {
        return jdbc.queryForList("""
                SELECT kind, at, down_regions, required_regions, actor, backfilled
                FROM incident_events WHERE incident_id = ? ORDER BY at, id
                """, id).stream()
                .map(IncidentEventsSchemaTest::row)
                .toList();
    }

    private static Tuple row(Map<String, Object> row) {
        return tuple(row.get("kind"), ((Timestamp) row.get("at")).toInstant(), row.get("down_regions"),
                row.get("required_regions"), row.get("actor"), row.get("backfilled"));
    }

    private void insert(String kind, String votes, String actor, boolean backfilled) {
        jdbc.update("""
                INSERT INTO incident_events (incident_id, kind, at, votes, actor, backfilled)
                VALUES (?, ?, ?, CAST(? AS jsonb), ?, ?)
                """, incidentId, kind, Timestamp.from(NOW), votes, actor, backfilled);
    }

    private static void assertRejected(Runnable insert) {
        assertThatThrownBy(insert::run).isInstanceOf(DataIntegrityViolationException.class);
    }
}
