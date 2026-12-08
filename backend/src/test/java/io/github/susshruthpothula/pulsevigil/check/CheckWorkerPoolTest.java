package io.github.susshruthpothula.pulsevigil.check;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import io.github.susshruthpothula.pulsevigil.metrics.PulsevigilMetrics;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(properties = {
        "pulsevigil.worker.enabled=true",
        "pulsevigil.worker.concurrency=2",
        "pulsevigil.worker.poll-timeout=200ms",
        "pulsevigil.worker.region=" + CheckWorkerPoolTest.REGION,
        "pulsevigil.regions=" + CheckWorkerPoolTest.REGION + "," + CheckWorkerPoolTest.OTHER_REGION,
        "pulsevigil.queue.key=" + CheckWorkerPoolTest.QUEUE_KEY
})
@Import(CheckWorkerPoolTest.TestCheckerConfig.class)
class CheckWorkerPoolTest {

    static final String QUEUE_KEY = "pulsevigil:checks:worker-test";
    static final String REGION = "eu-test";
    static final String OTHER_REGION = "us-test";
    private static final Duration WAIT = Duration.ofSeconds(10);

    @Autowired
    private CheckWorkerPool pool;

    @Autowired
    private CheckQueue queue;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private MeterRegistry meters;

    // results are checked here without touching the database
    @MockitoBean
    private CheckResultService results;

    private final RecordingChecker checker = TestCheckerConfig.CHECKER;

    private String key;

    @BeforeEach
    void setUp() {
        key = queue.keyFor(REGION);
        redis.delete(List.of(key, queue.keyFor(OTHER_REGION)));
        checker.reset();
        pool.start();
    }

    @AfterEach
    void tearDown() {
        checker.releaseAll();
        redis.delete(List.of(key, queue.keyFor(OTHER_REGION)));
    }

    @Test
    void regionThatIsNotListedStopsStartup() {
        assertThatThrownBy(() -> new CheckWorkerPool(queue, null, results, new CheckRegions(List.of("eu-test")),
                "ap-test", 1, Duration.ofMillis(200), Duration.ofMinutes(5),
                new PulsevigilMetrics(new SimpleMeterRegistry())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("'ap-test' is not in CHECK_REGIONS [eu-test]")
                .hasMessageContaining("PULSEVIGIL_WORKER_ENABLED=false");
    }

    @Test
    void runsEveryQueuedJob() {
        checker.releaseAll();

        queue.pushAll(REGION, jobs(1, 2, 3));

        await().atMost(WAIT).until(() -> checker.finished.get() == 3);
        assertThat(checker.started).containsExactlyInAnyOrder(1L, 2L, 3L);
        assertThat(redis.opsForList().size(key)).isZero();
    }

    @Test
    void savesTheOutcomeOfEveryCheck() {
        checker.releaseAll();
        checker.failFor(2L);
        Instant before = Instant.now();

        queue.pushAll(REGION, jobs(1, 2));

        verify(results, timeout(WAIT.toMillis()))
                .record(argThat(job -> job.monitorId() == 1L), eq(REGION), argThat(time -> !time.isBefore(before)),
                        eq(CheckOutcome.up(1, 200)));
        verify(results, timeout(WAIT.toMillis()))
                .record(argThat(job -> job.monitorId() == 2L), eq(REGION), any(),
                        argThat(outcome -> outcome.status() == CheckStatus.DOWN
                                && "simulated failure".equals(outcome.error())));
    }

    @Test
    void failedSaveDoesNotStopTheWorkers() {
        checker.releaseAll();
        doThrow(new IllegalStateException("database is down"))
                .when(results).record(argThat(job -> job.monitorId() == 1L), any(), any(), any());

        queue.pushAll(REGION, jobs(1, 2));

        verify(results, timeout(WAIT.toMillis())).record(argThat(job -> job.monitorId() == 2L), any(), any(), any());
    }

    @Test
    void leavesJobsForOtherRegionsAlone() throws InterruptedException {
        checker.releaseAll();

        queue.pushAll(OTHER_REGION, jobs(1));
        queue.pushAll(REGION, jobs(2));

        await().atMost(WAIT).until(() -> checker.finished.get() == 1);
        // a few more poll rounds, in case the pool would wrongly read the other list
        Thread.sleep(500);
        assertThat(checker.started).containsExactly(2L);
        assertThat(redis.opsForList().size(queue.keyFor(OTHER_REGION))).isEqualTo(1);
    }

    @Test
    void dropsJobsThatWaitedTooLong() throws InterruptedException {
        checker.releaseAll();

        queue.pushAll(REGION, List.of(job(1, Instant.now().minus(Duration.ofMinutes(10)))));
        queue.pushAll(REGION, jobs(2));

        await().atMost(WAIT).until(() -> checker.finished.get() == 1);
        // the fresh job after it still gets saved, the old one never does
        verify(results, timeout(WAIT.toMillis())).record(argThat(job -> job.monitorId() == 2L), any(), any(), any());
        Thread.sleep(500);
        assertThat(checker.started).containsExactly(2L);
        verify(results, never()).record(argThat(job -> job.monitorId() == 1L), any(), any(), any());
        assertThat(redis.opsForList().size(key)).isZero();
    }

    @Test
    void neverRunsMoreChecksThanTheConcurrencyLimit() throws InterruptedException {
        queue.pushAll(REGION, jobs(1, 2, 3, 4, 5));

        await().atMost(WAIT).until(() -> checker.started.size() == 2);
        // give the dispatcher time to take more jobs if it wrongly would
        Thread.sleep(500);
        assertThat(checker.started).hasSize(2);
        assertThat(redis.opsForList().size(key)).isEqualTo(3);
        assertThat(busy()).isEqualTo(2);

        checker.releaseAll();
        await().atMost(WAIT).until(() -> checker.finished.get() == 5);
        assertThat(checker.maxInFlight.get()).isEqualTo(2);
        await().atMost(WAIT).until(() -> busy() == 0);
    }

    @Test
    void failingCheckDoesNotStopTheWorkers() {
        checker.releaseAll();
        checker.failFor(1L);

        queue.pushAll(REGION, jobs(1, 2));

        await().atMost(WAIT).until(() -> checker.finished.get() == 2);
        assertThat(checker.started).containsExactlyInAnyOrder(1L, 2L);
    }

    @Test
    void stopLeavesNewJobsInTheQueue() {
        pool.stop();
        assertThat(pool.isRunning()).isFalse();

        queue.pushAll(REGION, jobs(1));

        assertThat(redis.opsForList().size(key)).isEqualTo(1);
        assertThat(checker.started).isEmpty();
    }

    @Test
    void countsChecksByOutcomeAndWhatWasDropped() {
        checker.releaseAll();
        checker.failFor(2L);
        doThrow(new IllegalStateException("database is down"))
                .when(results).record(argThat(job -> job.monitorId() == 5L), any(), any(), any());
        double up = count("pulsevigil.checks", "status", "UP");
        double down = count("pulsevigil.checks", "status", "DOWN");
        double stale = count("pulsevigil.checks.dropped", "reason", "stale");
        double unreadable = count("pulsevigil.checks.dropped", "reason", "unreadable");
        double error = count("pulsevigil.checks.dropped", "reason", "error");
        double unsaved = count("pulsevigil.checks.dropped", "reason", "unsaved");
        long timed = durations();

        queue.pushAll(REGION, jobs(1, 2, 5));
        queue.pushAll(REGION, List.of(job(3, Instant.now().minus(Duration.ofMinutes(10)))));
        queue.pushAll(REGION, List.of(new CheckJob(4, MonitorType.TCP, "db.example.com:5432", 5000, null,
                Instant.now())));
        redis.opsForList().leftPush(key, "not a job");

        await().atMost(WAIT).until(() -> count("pulsevigil.checks.dropped", "reason", "unreadable") > unreadable
                && count("pulsevigil.checks.dropped", "reason", "unsaved") > unsaved
                && count("pulsevigil.checks.dropped", "reason", "error") > error
                && count("pulsevigil.checks.dropped", "reason", "stale") > stale
                && count("pulsevigil.checks", "status", "UP") - up == 2);
        assertThat(count("pulsevigil.checks", "status", "UP") - up).isEqualTo(2);
        assertThat(count("pulsevigil.checks", "status", "DOWN") - down).isEqualTo(1);
        assertThat(count("pulsevigil.checks.dropped", "reason", "stale") - stale).isEqualTo(1);
        assertThat(count("pulsevigil.checks.dropped", "reason", "unreadable") - unreadable).isEqualTo(1);
        assertThat(count("pulsevigil.checks.dropped", "reason", "error") - error).isEqualTo(1);
        assertThat(count("pulsevigil.checks.dropped", "reason", "unsaved") - unsaved).isEqualTo(1);
        assertThat(durations() - timed).isEqualTo(3);
        assertThat(meters.find("pulsevigil.checks").tags("region", REGION, "type", "HTTP").counters()).isNotEmpty();
    }

    private double count(String name, String key, String value) {
        return meters.find(name).tags("region", REGION, key, value).counters().stream()
                .mapToDouble(Counter::count).sum();
    }

    private long durations() {
        return meters.find("pulsevigil.check.duration").tags("region", REGION).timers().stream()
                .mapToLong(Timer::count).sum();
    }

    private double busy() {
        return meters.get("pulsevigil.workers.busy").tag("region", REGION).gauge().value();
    }

    private static List<CheckJob> jobs(long... monitorIds) {
        Instant now = Instant.now();
        return LongStream.of(monitorIds).mapToObj(id -> job(id, now)).toList();
    }

    private static CheckJob job(long monitorId, Instant scheduledAt) {
        return new CheckJob(monitorId, MonitorType.HTTP, "https://example.com", 5000, 200, scheduledAt);
    }

    /**
     * Gives the pool a runner that only knows the recording checker. The checker is not a bean itself,
     * so it doesn't clash with the real checkers for the same type.
     */
    @TestConfiguration
    static class TestCheckerConfig {

        static final RecordingChecker CHECKER = new RecordingChecker();

        @Bean
        @Primary
        CheckRunner recordingCheckRunner() {
            return new CheckRunner(List.of(CHECKER));
        }
    }

    /** Records what ran and can hold checks open, so the test can see how many run at once. */
    static class RecordingChecker implements Checker {

        final Set<Long> started = ConcurrentHashMap.newKeySet();
        final AtomicInteger finished = new AtomicInteger();
        final AtomicInteger maxInFlight = new AtomicInteger();
        private final AtomicInteger inFlight = new AtomicInteger();
        private final Set<Long> failing = ConcurrentHashMap.newKeySet();
        private volatile CountDownLatch release = new CountDownLatch(1);

        void reset() {
            started.clear();
            failing.clear();
            finished.set(0);
            maxInFlight.set(0);
            inFlight.set(0);
            release = new CountDownLatch(1);
        }

        void releaseAll() {
            release.countDown();
        }

        void failFor(long monitorId) {
            failing.add(monitorId);
        }

        @Override
        public MonitorType type() {
            return MonitorType.HTTP;
        }

        @Override
        public CheckOutcome check(CheckJob job) {
            started.add(job.monitorId());
            maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            try {
                release.await();
                if (failing.contains(job.monitorId())) {
                    throw new IllegalStateException("simulated failure");
                }
                return CheckOutcome.up(1, 200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return CheckOutcome.down(1, null, "interrupted");
            } finally {
                inFlight.decrementAndGet();
                finished.incrementAndGet();
            }
        }
    }
}
