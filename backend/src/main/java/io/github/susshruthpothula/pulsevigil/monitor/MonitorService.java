package io.github.susshruthpothula.pulsevigil.monitor;

import io.github.susshruthpothula.pulsevigil.common.NotFoundException;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class MonitorService {

    private final MonitorRepository repository;

    public MonitorService(MonitorRepository repository) {
        this.repository = repository;
    }

    public List<MonitorResponse> list() {
        return repository.findAllByOrderByIdAsc().stream().map(MonitorResponse::from).toList();
    }

    public MonitorResponse get(long id) {
        return MonitorResponse.from(find(id));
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
        return MonitorResponse.from(repository.save(monitor));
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
        return MonitorResponse.from(repository.saveAndFlush(monitor));
    }

    @Transactional
    public void delete(long id) {
        repository.delete(find(id));
    }

    private Monitor find(long id) {
        return repository.findById(id)
                .orElseThrow(() -> new NotFoundException("Monitor " + id + " not found"));
    }
}
