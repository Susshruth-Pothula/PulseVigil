package io.github.susshruthpothula.pulsevigil.check;

import io.github.susshruthpothula.pulsevigil.metrics.PulsevigilMetrics;
import io.micrometer.core.instrument.Gauge;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Takes jobs off this agent's region queue in Redis and runs them, at most {@code concurrency} at a time.
 * One dispatcher thread waits on Redis. It only takes a job when a slot is free, so jobs we can't start yet
 * stay in Redis where another instance can pick them up. Each check runs on its own virtual thread.
 * Jobs older than {@code max-job-age} are dropped, so an agent that was down doesn't come back
 * and run a pile of old checks all at once.
 */
@Component
@ConditionalOnProperty(name = "pulsevigil.worker.enabled", havingValue = "true", matchIfMissing = true)
public class CheckWorkerPool implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(CheckWorkerPool.class);
    private static final Duration SHUTDOWN_WAIT = Duration.ofSeconds(10);
    private static final Duration RETRY_DELAY = Duration.ofSeconds(1);

    private final CheckQueue queue;
    private final CheckRunner runner;
    private final CheckResultService results;
    private final String region;
    private final Duration pollTimeout;
    private final Duration maxJobAge;
    private final Semaphore slots;
    private final PulsevigilMetrics metrics;
    private final AtomicInteger busy = new AtomicInteger();

    private volatile boolean running;
    private Thread dispatcher;
    private ExecutorService executor;

    public CheckWorkerPool(CheckQueue queue, CheckRunner runner, CheckResultService results, CheckRegions regions,
                           @Value("${pulsevigil.worker.region}") String region,
                           @Value("${pulsevigil.worker.concurrency}") int concurrency,
                           @Value("${pulsevigil.worker.poll-timeout}") Duration pollTimeout,
                           @Value("${pulsevigil.worker.max-job-age}") Duration maxJobAge,
                           PulsevigilMetrics metrics) {
        this.queue = queue;
        this.runner = runner;
        this.results = results;
        this.region = CheckRegions.validName(region);
        // otherwise this worker waits on a queue the scheduler never fills, without any error
        if (!regions.all().contains(this.region)) {
            throw new IllegalStateException("CHECK_REGION '" + this.region + "' is not in CHECK_REGIONS "
                    + regions.all() + ". Add it there, or turn this worker off with PULSEVIGIL_WORKER_ENABLED=false.");
        }
        this.pollTimeout = pollTimeout;
        this.maxJobAge = maxJobAge;
        this.slots = new Semaphore(concurrency);
        this.metrics = metrics;
        Gauge.builder("pulsevigil.workers.busy", busy, AtomicInteger::get)
                .description("Checks running right now")
                .tag("region", this.region)
                .register(metrics.registry());
    }

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        running = true;
        log.info("Running checks for region {}", region);
        executor = Executors.newVirtualThreadPerTaskExecutor();
        dispatcher = Thread.ofPlatform().name("check-dispatcher").daemon().start(this::dispatch);
    }

    @Override
    public synchronized void stop() {
        if (!running) {
            return;
        }
        running = false;
        try {
            // let the dispatcher finish its current wait on Redis, so a job it just took still gets run
            dispatcher.join(pollTimeout.plus(RETRY_DELAY).toMillis());
            dispatcher.interrupt();
            executor.shutdown();
            if (!executor.awaitTermination(SHUTDOWN_WAIT.toMillis(), TimeUnit.MILLISECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private void dispatch() {
        while (running) {
            try {
                slots.acquire();
            } catch (InterruptedException e) {
                return;
            }
            boolean handedOff = false;
            try {
                Optional<CheckJob> job = queue.take(region, pollTimeout);
                if (job.isPresent() && isStale(job.get())) {
                    log.debug("Dropping the check for monitor {} queued at {}, it's too old",
                            job.get().monitorId(), job.get().scheduledAt());
                    metrics.checkDropped(region, PulsevigilMetrics.DropReason.STALE);
                } else if (job.isPresent()) {
                    executor.execute(() -> runAndFreeSlot(job.get()));
                    handedOff = true;
                }
            } catch (RuntimeException e) {
                log.warn("Could not take a job from the queue: {}", e.getMessage());
                if (!pause()) {
                    return;
                }
            } finally {
                if (!handedOff) {
                    slots.release();
                }
            }
        }
    }

    private void runAndFreeSlot(CheckJob job) {
        busy.incrementAndGet();
        try {
            Instant checkedAt = Instant.now();
            CheckOutcome outcome;
            try {
                outcome = runner.run(job);
            } catch (RuntimeException e) {
                log.warn("Check for monitor {} failed to run: {}", job.monitorId(), e.getMessage());
                metrics.checkDropped(region, PulsevigilMetrics.DropReason.ERROR);
                return;
            }
            metrics.checkCompleted(region, job.type(), outcome.status(), outcome.responseTimeMs());
            log.debug("Monitor {} is {} ({} ms)", job.monitorId(), outcome.status(), outcome.responseTimeMs());
            try {
                results.record(job, region, checkedAt, outcome);
            } catch (RuntimeException e) {
                log.warn("Could not save the result for monitor {}: {}", job.monitorId(), e.getMessage());
                metrics.checkDropped(region, PulsevigilMetrics.DropReason.UNSAVED);
            }
        } finally {
            busy.decrementAndGet();
            slots.release();
        }
    }

    private boolean isStale(CheckJob job) {
        return job.scheduledAt() != null && job.scheduledAt().isBefore(Instant.now().minus(maxJobAge));
    }

    // wait a little before retrying, so a Redis outage doesn't turn into a busy loop
    private boolean pause() {
        try {
            Thread.sleep(RETRY_DELAY);
            return true;
        } catch (InterruptedException e) {
            return false;
        }
    }
}
