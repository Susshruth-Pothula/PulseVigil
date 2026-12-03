package io.github.susshruthpothula.pulsevigil.monitor;

import io.github.susshruthpothula.pulsevigil.common.NotFoundException;
import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindowRepository;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class MonitorService {

    private final MonitorRepository repository;
    private final MaintenanceWindowRepository maintenance;

    public MonitorService(MonitorRepository repository, MaintenanceWindowRepository maintenance) {
        this.repository = repository;
        this.maintenance = maintenance;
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
        // a new monitor can't be in a maintenance window yet
        return MonitorResponse.from(repository.save(monitor), false);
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
        return withMaintenance(repository.saveAndFlush(monitor));
    }

    @Transactional
    public void delete(long id) {
        repository.delete(find(id));
    }

    private MonitorResponse withMaintenance(Monitor monitor) {
        return MonitorResponse.from(monitor, maintenance.isUnderMaintenance(monitor.getId(), Instant.now()));
    }

    private Monitor find(long id) {
        return repository.findById(id)
                .orElseThrow(() -> new NotFoundException("Monitor " + id + " not found"));
    }
}
