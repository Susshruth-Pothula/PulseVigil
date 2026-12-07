package io.github.susshruthpothula.pulsevigil.maintenance;

import io.github.susshruthpothula.pulsevigil.common.BadRequestException;
import io.github.susshruthpothula.pulsevigil.common.ConflictException;
import io.github.susshruthpothula.pulsevigil.common.NotFoundException;
import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindow.Status;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class MaintenanceWindowService {

    private static final Logger log = LoggerFactory.getLogger(MaintenanceWindowService.class);

    public enum StatusFilter { UPCOMING, ACTIVE, ENDED, ALL }

    static final int MAX_MONITORS = 100;
    static final int DEFAULT_LIMIT = 50;
    static final int MAX_LIMIT = 500;
    static final Duration MAX_START_IN_PAST = Duration.ofMinutes(5);
    static final Duration MAX_LENGTH = Duration.ofDays(7);

    private final MaintenanceWindowRepository windows;
    private final MonitorRepository monitors;

    public MaintenanceWindowService(MaintenanceWindowRepository windows, MonitorRepository monitors) {
        this.windows = windows;
        this.monitors = monitors;
    }

    public List<MaintenanceWindowResponse> list(StatusFilter status, int limit, Instant now) {
        PageRequest page = PageRequest.of(0, Math.clamp(limit, 1, MAX_LIMIT));
        List<MaintenanceWindow> found = switch (status) {
            case UPCOMING -> windows.findUpcoming(now, page);
            case ACTIVE -> windows.findActive(now, page);
            case ENDED -> windows.findEnded(now, page);
            case ALL -> windows.findAllByOrderByStartsAtDescIdDesc(page);
        };
        return found.stream().map(window -> MaintenanceWindowResponse.from(window, now)).toList();
    }

    public MaintenanceWindowResponse get(long id, Instant now) {
        return MaintenanceWindowResponse.from(find(id), now);
    }

    @Transactional
    public MaintenanceWindowResponse create(MaintenanceWindowRequest request, String createdBy, Instant now) {
        Set<Long> monitorIds = validate(request, now);
        MaintenanceWindow window = windows.save(new MaintenanceWindow(request.title().strip(), request.startsAt(),
                request.endsAt(), monitorIds, createdBy));
        log.info("Maintenance window {} added by {}: {} to {}, {} monitors", window.getId(), createdBy,
                window.getStartsAt(), window.getEndsAt(), monitorIds.size());
        return MaintenanceWindowResponse.from(window, now);
    }

    @Transactional
    public MaintenanceWindowResponse update(long id, MaintenanceWindowRequest request, Instant now) {
        MaintenanceWindow window = find(id);
        requireUpcoming(window, now, "changed");
        Set<Long> monitorIds = validate(request, now);
        window.update(request.title().strip(), request.startsAt(), request.endsAt(), monitorIds);
        return MaintenanceWindowResponse.from(windows.saveAndFlush(window), now);
    }

    @Transactional
    public void delete(long id, Instant now) {
        MaintenanceWindow window = find(id);
        requireUpcoming(window, now, "deleted");
        windows.delete(window);
        windows.flush();
    }

    @Transactional
    public MaintenanceWindowResponse end(long id, String by, Instant now) {
        MaintenanceWindow window = find(id);
        if (window.statusAt(now) == Status.UPCOMING) {
            throw new ConflictException("Maintenance window " + id + " hasn't started yet. Delete it instead.");
        }
        if (window.end(now)) {
            windows.saveAndFlush(window);
            log.info("Maintenance window {} ended early by {}", id, by);
        }
        return MaintenanceWindowResponse.from(window, now);
    }

    private static void requireUpcoming(MaintenanceWindow window, Instant now, String what) {
        Status status = window.statusAt(now);
        if (status == Status.ACTIVE) {
            throw new ConflictException("Maintenance window " + window.getId() + " has already started and can't be "
                    + what + ". It can only be ended early.");
        }
        if (status == Status.ENDED) {
            throw new ConflictException("Maintenance window " + window.getId() + " has ended and can't be " + what);
        }
    }

    private Set<Long> validate(MaintenanceWindowRequest request, Instant now) {
        if (!request.endsAt().isAfter(request.startsAt())) {
            throw new BadRequestException("endsAt must be after startsAt");
        }
        if (request.startsAt().isBefore(now.minus(MAX_START_IN_PAST))) {
            throw new BadRequestException("startsAt can be at most " + MAX_START_IN_PAST.toMinutes()
                    + " minutes in the past");
        }
        if (Duration.between(request.startsAt(), request.endsAt()).compareTo(MAX_LENGTH) > 0) {
            throw new BadRequestException("A maintenance window can be at most " + MAX_LENGTH.toDays() + " days long");
        }
        Set<Long> monitorIds = new LinkedHashSet<>(request.monitorIds());
        Set<Long> found = monitors.findAllById(monitorIds).stream().map(Monitor::getId).collect(Collectors.toSet());
        List<Long> missing = monitorIds.stream().filter(monitorId -> !found.contains(monitorId)).toList();
        if (!missing.isEmpty()) {
            throw new BadRequestException("Unknown monitors: " + missing.stream().map(String::valueOf)
                    .collect(Collectors.joining(", ")));
        }
        return monitorIds;
    }

    private MaintenanceWindow find(long id) {
        return windows.findById(id)
                .orElseThrow(() -> new NotFoundException("Maintenance window " + id + " not found"));
    }
}
