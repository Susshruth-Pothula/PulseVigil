package io.github.susshruthpothula.pulsevigil.incident;

import io.github.susshruthpothula.pulsevigil.incident.IncidentService.StatusFilter;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class IncidentController {

    private final IncidentService service;

    public IncidentController(IncidentService service) {
        this.service = service;
    }

    /** Incidents of all monitors, newest first. {@code status} is open, resolved or all; {@code limit} is 1-500. */
    @GetMapping("/api/incidents")
    public List<IncidentResponse> list(@RequestParam(defaultValue = "all") String status,
                                       @RequestParam(defaultValue = "" + IncidentService.DEFAULT_LIMIT) int limit) {
        return service.list(parseStatus(status), limit);
    }

    @GetMapping("/api/monitors/{monitorId}/incidents")
    public List<IncidentResponse> forMonitor(@PathVariable long monitorId,
                                             @RequestParam(defaultValue = "" + IncidentService.DEFAULT_LIMIT) int limit) {
        return service.forMonitor(monitorId, limit);
    }

    private static StatusFilter parseStatus(String status) {
        for (StatusFilter filter : StatusFilter.values()) {
            if (filter.name().equalsIgnoreCase(status)) {
                return filter;
            }
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "status must be open, resolved or all");
    }

    // admin only, through the rule for non-GET /api/** requests
    @PostMapping("/api/incidents/{id}/acknowledge")
    public IncidentResponse acknowledge(@PathVariable long id, Authentication authentication) {
        return service.acknowledge(id, authentication.getName(), Instant.now());
    }
}
