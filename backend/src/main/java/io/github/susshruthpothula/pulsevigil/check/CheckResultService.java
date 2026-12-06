package io.github.susshruthpothula.pulsevigil.check;

import io.github.susshruthpothula.pulsevigil.common.NotFoundException;
import io.github.susshruthpothula.pulsevigil.live.LiveEvent;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CheckResultService {

    static final int DEFAULT_LIMIT = 50;
    static final int MAX_LIMIT = 500;
    static final int MAX_ERROR_LENGTH = 500;

    private static final Logger log = LoggerFactory.getLogger(CheckResultService.class);

    private final CheckResultRepository results;
    private final MonitorRepository monitors;
    private final ApplicationEventPublisher events;

    public CheckResultService(CheckResultRepository results, MonitorRepository monitors,
                              ApplicationEventPublisher events) {
        this.results = results;
        this.monitors = monitors;
        this.events = events;
    }

    public void record(CheckJob job, String region, Instant checkedAt, CheckOutcome outcome) {
        CheckResult result = new CheckResult(job.monitorId(), region, checkedAt, outcome.status(),
                outcome.responseTimeMs(), outcome.statusCode(), truncate(outcome.error()));
        try {
            results.save(result);
        } catch (DataIntegrityViolationException e) {
            // the monitor can be deleted while its job is still in the queue
            if (!monitors.existsById(job.monitorId())) {
                log.debug("Skipping result for monitor {}, it was deleted", job.monitorId());
                return;
            }
            throw e;
        }
        // not in a transaction here: save() has committed already, so the live event goes out straight away
        events.publishEvent(new LiveEvent.CheckResult(job.monitorId(), region, outcome.status(),
                outcome.responseTimeMs(), result.getCheckedAt()));
    }

    @Transactional(readOnly = true)
    public List<CheckResultResponse> latest(long monitorId, int limit) {
        if (!monitors.existsById(monitorId)) {
            throw new NotFoundException("Monitor " + monitorId + " not found");
        }
        PageRequest page = PageRequest.of(0, Math.clamp(limit, 1, MAX_LIMIT));
        return results.findByMonitorIdOrderByCheckedAtDesc(monitorId, page).stream()
                .map(CheckResultResponse::from)
                .toList();
    }

    private static String truncate(String error) {
        return error == null || error.length() <= MAX_ERROR_LENGTH ? error : error.substring(0, MAX_ERROR_LENGTH);
    }
}
