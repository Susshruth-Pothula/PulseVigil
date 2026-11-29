package io.github.susshruthpothula.pulsevigil.check;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import jakarta.persistence.EntityManagerFactory;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;

@SpringBootTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
class CheckResultRepositoryTest {

    @Autowired
    private MonitorRepository monitors;

    @Autowired
    private CheckResultRepository results;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private Monitor monitor;
    private Statistics statistics;

    @BeforeEach
    void setUp() {
        monitor = monitors.save(new Monitor("Example", MonitorType.HTTP, "https://example.com", 60, 5000, 200, true));
        statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    }

    @AfterEach
    void tearDown() {
        // check_results rows go with the monitor through ON DELETE CASCADE
        monitors.delete(monitor);
    }

    @Test
    void newResultIsSavedWithASingleInsert() {
        CheckResult result = new CheckResult(monitor.getId(), "local", Instant.now(), CheckStatus.UP, 42, 200, null);
        assertThat(result.isNew()).isTrue();

        statistics.clear();
        results.save(result);

        assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
        assertThat(statistics.getEntityInsertCount()).isEqualTo(1);
        assertThat(result.isNew()).isFalse();
    }

    @Test
    void savedResultCanBeLoadedByCompositeId() {
        Instant checkedAt = Instant.parse("2026-11-19T10:15:30.123456789Z");
        CheckResult saved = results.save(new CheckResult(monitor.getId(), "local", checkedAt, CheckStatus.DOWN, 5000, null, "timeout"));

        assertThat(saved.getCheckedAt()).isEqualTo(Instant.parse("2026-11-19T10:15:30.123456Z"));

        CheckResult loaded = results.findById(saved.getId()).orElseThrow();

        assertThat(loaded).isNotSameAs(saved);
        assertThat(loaded.isNew()).isFalse();
        assertThat(loaded.getId()).isEqualTo(saved.getId());
        assertThat(loaded.getCheckedAt()).isEqualTo(saved.getCheckedAt());
        assertThat(loaded.getRegion()).isEqualTo("local");
        assertThat(loaded.getStatus()).isEqualTo(CheckStatus.DOWN);
        assertThat(loaded.getError()).isEqualTo("timeout");
    }

    @Test
    void latestResultsComeBackNewestFirst() {
        Instant now = Instant.now();
        results.save(new CheckResult(monitor.getId(), "local", now.minusSeconds(120), CheckStatus.UP, 30, 200, null));
        results.save(new CheckResult(monitor.getId(), "local", now.minusSeconds(60), CheckStatus.DOWN, 5000, null, "timeout"));
        results.save(new CheckResult(monitor.getId(), "local", now, CheckStatus.UP, 25, 200, null));

        var latest = results.findByMonitorIdOrderByCheckedAtDesc(monitor.getId(), PageRequest.of(0, 2));

        assertThat(latest).extracting(CheckResult::getCheckedAt)
                .containsExactly(now.truncatedTo(ChronoUnit.MICROS), now.minusSeconds(60).truncatedTo(ChronoUnit.MICROS));
    }

    @Test
    void idsWithTheSameValuesAreEqual() {
        UUID uuid = UUID.randomUUID();
        Instant time = Instant.parse("2026-11-19T10:15:30.123456Z");

        CheckResultId a = new CheckResultId(uuid, time);
        CheckResultId b = new CheckResultId(uuid, time);

        assertThat(a).isEqualTo(b).hasSameHashCodeAs(b);
        assertThat(a).isNotEqualTo(new CheckResultId(UUID.randomUUID(), time));
        assertThat(a).isNotEqualTo(new CheckResultId(uuid, time.plusMillis(1)));
    }
}
