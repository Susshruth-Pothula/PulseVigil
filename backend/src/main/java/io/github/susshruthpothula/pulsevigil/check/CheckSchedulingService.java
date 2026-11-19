package io.github.susshruthpothula.pulsevigil.check;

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
    private final int batchSize;

    public CheckSchedulingService(MonitorRepository monitors, CheckQueue queue,
                                  @Value("${pulsevigil.scheduler.batch-size}") int batchSize) {
        this.monitors = monitors;
        this.queue = queue;
        this.batchSize = batchSize;
    }

    /**
     * Queues a job for every monitor that is due and moves its next check forward.
     * Jobs go to Redis before the transaction commits. If the commit fails, a check can run twice,
     * but a due check is never lost.
     */
    @Transactional
    public int queueDueChecks(Instant now) {
        List<Monitor> due = monitors.findDueForUpdate(now, batchSize);
        queue.pushAll(due.stream().map(monitor -> CheckJob.from(monitor, now)).toList());
        for (Monitor monitor : due) {
            monitor.scheduleNext(nextCheckAt(monitor.getNextCheckAt(), monitor.getIntervalSeconds(), now));
        }
        return due.size();
    }

    // Stay on the monitor's interval, but after a pause start again from now instead of queueing old checks.
    static Instant nextCheckAt(Instant previous, int intervalSeconds, Instant now) {
        Instant next = previous.plusSeconds(intervalSeconds);
        return next.isAfter(now) ? next : now.plusSeconds(intervalSeconds);
    }
}
