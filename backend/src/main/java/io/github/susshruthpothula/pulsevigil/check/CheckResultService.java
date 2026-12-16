package io.github.susshruthpothula.pulsevigil.check;

import io.github.susshruthpothula.pulsevigil.common.BadRequestException;
import io.github.susshruthpothula.pulsevigil.common.NotFoundException;
import io.github.susshruthpothula.pulsevigil.live.LiveEvent;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import java.time.Duration;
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
    static final int RANGE_PAGE_SIZE = 1000;
    static final Duration MAX_RANGE = Duration.ofHours(6);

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
            if (!monitors.existsById(job.monitorId())) {
                log.debug("Skipping result for monitor {}, it was deleted", job.monitorId());
                return;
            }
            throw e;
        }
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

    @Transactional(readOnly = true)
    public ResultRangeResponse range(long monitorId, Instant from, Instant to, String cursor) {
        if (!from.isBefore(to)) {
            throw new BadRequestException("from must be before to");
        }
        if (Duration.between(from, to).compareTo(MAX_RANGE) > 0) {
            throw new BadRequestException("from and to can be at most " + MAX_RANGE.toHours() + " hours apart");
        }
        ResultCursor after = cursor == null ? null : ResultCursor.decode(cursor);
        if (!monitors.existsById(monitorId)) {
            throw new NotFoundException("Monitor " + monitorId + " not found");
        }
        List<CheckResult> found = after == null
                ? results.findRange(monitorId, from, to, RANGE_PAGE_SIZE + 1)
                : results.findRangeAfter(monitorId, from, to, after.checkedAt(), after.id(), RANGE_PAGE_SIZE + 1);
        boolean more = found.size() > RANGE_PAGE_SIZE;
        List<CheckResult> page = more ? found.subList(0, RANGE_PAGE_SIZE) : found;
        String next = more ? ResultCursor.after(page.getLast()).encode() : null;
        return new ResultRangeResponse(from, to, page.stream().map(CheckResultResponse::from).toList(), next);
    }

    private static String truncate(String error) {
        return error == null || error.length() <= MAX_ERROR_LENGTH ? error : error.substring(0, MAX_ERROR_LENGTH);
    }
}
