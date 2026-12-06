package io.github.susshruthpothula.pulsevigil.monitor;

import io.github.susshruthpothula.pulsevigil.common.NotFoundException;
import io.github.susshruthpothula.pulsevigil.live.LiveEvent;
import io.github.susshruthpothula.pulsevigil.live.LiveEvent.MonitorChange;
import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindowRepository;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class MonitorService {

    private final MonitorRepository repository;
    private final MaintenanceWindowRepository maintenance;
    private final ApplicationEventPublisher events;

    public MonitorService(MonitorRepository repository, MaintenanceWindowRepository maintenance,
                          ApplicationEventPublisher events) {
        this.repository = repository;
        this.maintenance = maintenance;
        this.events = events;
    }

    public List<MonitorResponse> list() {
        // one query for all monitors, not one per monitor
        Set<Long> inMaintenance = new HashSet<>(maintenance.findMonitorIdsUnderMaintenance(Instant.now()));
        return repository.findAllByOrderByIdAsc().stream()
                .map(monitor -> MonitorResponse.from(monitor, inMaintenance.contains(monitor.getId())))
                .toList();
    }

    public MonitorResponse get(long id) {
        return withMaintenance(find(id));
    }

    @Transactional
    public MonitorResponse create(MonitorRequest request) {
        Monitor monitor = new Monitor(
                request.name().strip(),
                request.type(),
                request.target().strip(),
                request.intervalOrDefault(),
                request.timeoutOrDefault(),
                request.expectedStatus(),
                request.enabledOrDefault());
        Monitor saved = repository.save(monitor);
        live(saved.getId(), MonitorChange.CREATED);
        // a new monitor can't be in a maintenance window yet
        return MonitorResponse.from(saved, false);
    }

    @Transactional
    public MonitorResponse update(long id, MonitorRequest request) {
        Monitor monitor = find(id);
        monitor.update(
                request.name().strip(),
                request.type(),
                request.target().strip(),
                request.intervalOrDefault(),
                request.timeoutOrDefault(),
                request.expectedStatus(),
                request.enabledOrDefault());
        Monitor saved = repository.saveAndFlush(monitor);
        live(id, MonitorChange.UPDATED);
        return withMaintenance(saved);
    }

    @Transactional
    public void delete(long id) {
        repository.delete(find(id));
        live(id, MonitorChange.DELETED);
    }

    // sent to dashboards only once this transaction commits (see LiveEventPublisher)
    private void live(long id, MonitorChange change) {
        events.publishEvent(new LiveEvent.MonitorChanged(id, change));
    }

    private MonitorResponse withMaintenance(Monitor monitor) {
        return MonitorResponse.from(monitor, maintenance.isUnderMaintenance(monitor.getId(), Instant.now()));
    }

    private Monitor find(long id) {
        return repository.findById(id)
                .orElseThrow(() -> new NotFoundException("Monitor " + id + " not found"));
    }
}
