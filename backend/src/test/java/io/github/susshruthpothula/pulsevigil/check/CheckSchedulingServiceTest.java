package io.github.susshruthpothula.pulsevigil.check;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import io.micrometer.core.instrument.MeterRegistry;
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

@SpringBootTest(properties = {
        "pulsevigil.queue.key=" + CheckSchedulingServiceTest.QUEUE_KEY,
        "pulsevigil.regions=eu-test, us-test"
})
class CheckSchedulingServiceTest {

    static final String QUEUE_KEY = "pulsevigil:checks:test";
    private static final String EU = "eu-test";
    private static final String US = "us-test";

    // Far in the past, so monitors already in a local dev database are never due in these tests.
    private static final Instant NOW = Instant.parse("2000-01-01T00:01:00Z");

    @Autowired
    private CheckSchedulingService schedulingService;

    @Autowired
    private MonitorRepository monitors;

    @Autowired
    private CheckQueue queue;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private MeterRegistry meters;

    private final List<Monitor> created = new ArrayList<>();

    @BeforeEach
    void clearQueues() {
        redis.delete(List.of(queue.keyFor(EU), queue.keyFor(US)));
    }

    @AfterEach
    void cleanUp() {
        monitors.deleteAll(created);
        redis.delete(List.of(queue.keyFor(EU), queue.keyFor(US)));
    }

    @Test
    void queuesOnlyEnabledMonitorsThatAreDue() {
        Monitor due = save("Due", true, NOW.minusSeconds(10));
        Monitor late = save("Late", true, NOW.minusSeconds(3600));
        save("Later", true, NOW.plusSeconds(30));
        save("Disabled", false, NOW.minusSeconds(10));

        int queued = schedulingService.queueDueChecks(NOW);

        assertThat(queued).isEqualTo(2);
        assertThat(queuedJobs(EU)).extracting(CheckJob::monitorId)
                .containsExactlyInAnyOrder(due.getId(), late.getId());
    }

    @Test
    void everyRegionGetsTheSameJobs() {
        save("Due", true, NOW.minusSeconds(10));
        save("Late", true, NOW.minusSeconds(3600));

        double euBefore = queued(EU);
        double usBefore = queued(US);

        schedulingService.queueDueChecks(NOW);

        assertThat(queuedJobs(EU)).hasSize(2);
        assertThat(queuedJobs(US)).containsExactlyElementsOf(queuedJobs(EU));
        assertThat(queued(EU) - euBefore).isEqualTo(2);
        assertThat(queued(US) - usBefore).isEqualTo(2);
    }

    private double queued(String region) {
        var counter = meters.find("pulsevigil.checks.queued").tag("region", region).counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    void jobCarriesWhatTheWorkerNeeds() {
        Monitor due = save("Due", true, NOW.minusSeconds(10));

        schedulingService.queueDueChecks(NOW);

        assertThat(queuedJobs(EU)).containsExactly(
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
        assertThat(redis.opsForList().size(queue.keyFor(EU))).isEqualTo(1);
        assertThat(redis.opsForList().size(queue.keyFor(US))).isEqualTo(1);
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

    private List<CheckJob> queuedJobs(String region) {
        return redis.opsForList().range(queue.keyFor(region), 0, -1).stream()
                .map(value -> jsonMapper.readValue(value, CheckJob.class))
                .toList();
    }
}
