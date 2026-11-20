package io.github.susshruthpothula.pulsevigil.check;

import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class CheckRunner {

    private final Map<MonitorType, Checker> checkers = new EnumMap<>(MonitorType.class);

    public CheckRunner(List<Checker> checkers) {
        for (Checker checker : checkers) {
            if (this.checkers.putIfAbsent(checker.type(), checker) != null) {
                throw new IllegalStateException("More than one checker for " + checker.type());
            }
        }
    }

    /**
     * Runs the check for this job. A checker that throws counts as a failed check, not a crashed worker.
     */
    public CheckOutcome run(CheckJob job) {
        Checker checker = checkers.get(job.type());
        if (checker == null) {
            throw new IllegalStateException("No checker for " + job.type());
        }
        long start = System.nanoTime();
        try {
            return checker.check(job);
        } catch (RuntimeException e) {
            int elapsedMs = (int) ((System.nanoTime() - start) / 1_000_000);
            String error = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            return CheckOutcome.down(elapsedMs, null, error);
        }
    }
}
