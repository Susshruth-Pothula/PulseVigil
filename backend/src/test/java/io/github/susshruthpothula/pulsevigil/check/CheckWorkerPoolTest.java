package io.github.susshruthpothula.pulsevigil.check;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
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

@SpringBootTest(properties = {
        "pulsevigil.worker.enabled=true",
        "pulsevigil.worker.concurrency=2",
        "pulsevigil.worker.poll-timeout=200ms",
        "pulsevigil.queue.key=" + CheckWorkerPoolTest.QUEUE_KEY
})
@Import(CheckWorkerPoolTest.TestCheckerConfig.class)
class CheckWorkerPoolTest {

    static final String QUEUE_KEY = "pulsevigil:checks:worker-test";
    private static final Duration WAIT = Duration.ofSeconds(10);

    @Autowired
    private CheckWorkerPool pool;

    @Autowired
    private CheckQueue queue;

    @Autowired
    private StringRedisTemplate redis;

    private final RecordingChecker checker = TestCheckerConfig.CHECKER;

    @BeforeEach
    void setUp() {
        redis.delete(QUEUE_KEY);
        checker.reset();
        pool.start();
    }

    @AfterEach
    void tearDown() {
        checker.releaseAll();
        redis.delete(QUEUE_KEY);
    }

    @Test
    void runsEveryQueuedJob() {
        checker.releaseAll();

        queue.pushAll(jobs(1, 2, 3));

        await().atMost(WAIT).until(() -> checker.finished.get() == 3);
        assertThat(checker.started).containsExactlyInAnyOrder(1L, 2L, 3L);
        assertThat(redis.opsForList().size(QUEUE_KEY)).isZero();
    }

    @Test
    void neverRunsMoreChecksThanTheConcurrencyLimit() throws InterruptedException {
        queue.pushAll(jobs(1, 2, 3, 4, 5));

        await().atMost(WAIT).until(() -> checker.started.size() == 2);
        // give the dispatcher time to take more jobs if it wrongly would
        Thread.sleep(500);
        assertThat(checker.started).hasSize(2);
        assertThat(redis.opsForList().size(QUEUE_KEY)).isEqualTo(3);

        checker.releaseAll();
        await().atMost(WAIT).until(() -> checker.finished.get() == 5);
        assertThat(checker.maxInFlight.get()).isEqualTo(2);
    }

    @Test
    void failingCheckDoesNotStopTheWorkers() {
        checker.releaseAll();
        checker.failFor(1L);

        queue.pushAll(jobs(1, 2));

        await().atMost(WAIT).until(() -> checker.finished.get() == 2);
        assertThat(checker.started).containsExactlyInAnyOrder(1L, 2L);
    }

    @Test
    void stopLeavesNewJobsInTheQueue() {
        pool.stop();
        assertThat(pool.isRunning()).isFalse();

        queue.pushAll(jobs(1));

        assertThat(redis.opsForList().size(QUEUE_KEY)).isEqualTo(1);
        assertThat(checker.started).isEmpty();
    }

    private static List<CheckJob> jobs(long... monitorIds) {
        Instant now = Instant.now();
        return LongStream.of(monitorIds)
                .mapToObj(id -> new CheckJob(id, MonitorType.HTTP, "https://example.com", 5000, 200, now))
                .toList();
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
