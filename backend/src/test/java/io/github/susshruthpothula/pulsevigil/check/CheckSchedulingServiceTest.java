package io.github.susshruthpothula.pulsevigil.check;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = "pulsevigil.queue.key=" + CheckSchedulingServiceTest.QUEUE_KEY)
class CheckSchedulingServiceTest {

    static final String QUEUE_KEY = "pulsevigil:checks:test";

    // Far in the past, so monitors already in a local dev database are never due in these tests.
    private static final Instant NOW = Instant.parse("2000-01-01T00:01:00Z");

    @Autowired
    private CheckSchedulingService schedulingService;

    @Autowired
    private MonitorRepository monitors;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private JsonMapper jsonMapper;

    private final List<Monitor> created = new ArrayList<>();

    @BeforeEach
    void clearQueue() {
        redis.delete(QUEUE_KEY);
    }

    @AfterEach
    void cleanUp() {
        monitors.deleteAll(created);
        redis.delete(QUEUE_KEY);
    }

    @Test
    void queuesOnlyEnabledMonitorsThatAreDue() {
        Monitor due = save("Due", true, NOW.minusSeconds(10));
        Monitor late = save("Late", true, NOW.minusSeconds(3600));
        save("Later", true, NOW.plusSeconds(30));
        save("Disabled", false, NOW.minusSeconds(10));

        int queued = schedulingService.queueDueChecks(NOW);

        assertThat(queued).isEqualTo(2);
        assertThat(queuedJobs()).extracting(CheckJob::monitorId)
                .containsExactlyInAnyOrder(due.getId(), late.getId());
    }

    @Test
    void jobCarriesWhatTheWorkerNeeds() {
        Monitor due = save("Due", true, NOW.minusSeconds(10));

        schedulingService.queueDueChecks(NOW);

        assertThat(queuedJobs()).containsExactly(
                new CheckJob(due.getId(), MonitorType.HTTP, "https://example.com", 5000, 200, NOW));
    }

    @Test
    void queuedMonitorIsMovedToItsNextCheck() {
        Monitor due = save("Due", true, NOW.minusSeconds(10));
        Monitor late = save("Late", true, NOW.minusSeconds(3600));

        schedulingService.queueDueChecks(NOW);

        assertThat(reload(due).getNextCheckAt()).isEqualTo(NOW.plusSeconds(50));
        assertThat(reload(late).getNextCheckAt()).isEqualTo(NOW.plusSeconds(60));
    }

    @Test
    void secondRunAtTheSameTimeQueuesNothing() {
        save("Due", true, NOW.minusSeconds(10));

        assertThat(schedulingService.queueDueChecks(NOW)).isEqualTo(1);
        assertThat(schedulingService.queueDueChecks(NOW)).isZero();
        assertThat(redis.opsForList().size(QUEUE_KEY)).isEqualTo(1);
    }

    private Monitor save(String name, boolean enabled, Instant nextCheckAt) {
        Monitor monitor = new Monitor(name, MonitorType.HTTP, "https://example.com", 60, 5000, 200, enabled);
        monitor.scheduleNext(nextCheckAt);
        Monitor saved = monitors.save(monitor);
        created.add(saved);
        return saved;
    }

    private Monitor reload(Monitor monitor) {
        return monitors.findById(monitor.getId()).orElseThrow();
    }

    private List<CheckJob> queuedJobs() {
        return redis.opsForList().range(QUEUE_KEY, 0, -1).stream()
                .map(value -> jsonMapper.readValue(value, CheckJob.class))
                .toList();
    }
}
