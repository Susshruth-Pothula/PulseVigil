package io.github.susshruthpothula.pulsevigil.check;

import io.github.susshruthpothula.pulsevigil.metrics.PulsevigilMetrics;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CheckSchedulingService {

    private final MonitorRepository monitors;
    private final CheckQueue queue;
    private final CheckRegions regions;
    private final int batchSize;
    private final PulsevigilMetrics metrics;

    public CheckSchedulingService(MonitorRepository monitors, CheckQueue queue, CheckRegions regions,
                                  @Value("${pulsevigil.scheduler.batch-size}") int batchSize,
                                  PulsevigilMetrics metrics) {
        this.monitors = monitors;
        this.queue = queue;
        this.regions = regions;
        this.batchSize = batchSize;
        this.metrics = metrics;
    }

    /**
     * Queues a job for every monitor that is due, once in every region, and moves its next check forward.
     * Jobs go to Redis before the transaction commits. If the commit fails, a check can run twice,
     * but a due check is never lost.
     */
    @Transactional
    public int queueDueChecks(Instant now) {
        List<Monitor> due = monitors.findDueForUpdate(now, batchSize);
        List<CheckJob> jobs = due.stream().map(monitor -> CheckJob.from(monitor, now)).toList();
        for (String region : regions.all()) {
            queue.pushAll(region, jobs);
            if (!jobs.isEmpty()) {
                metrics.checksQueued(region, jobs.size());
            }
        }
        for (Monitor monitor : due) {
            monitor.scheduleNext(nextCheckAt(monitor.getNextCheckAt(), monitor.getIntervalSeconds(), now));
        }
        // the number of monitors queued, not jobs (that's this times the number of regions)
        return due.size();
    }

    // Stay on the monitor's interval, but after a pause start again from now instead of queueing old checks.
    static Instant nextCheckAt(Instant previous, int intervalSeconds, Instant now) {
        Instant next = previous.plusSeconds(intervalSeconds);
        return next.isAfter(now) ? next : now.plusSeconds(intervalSeconds);
    }
}
