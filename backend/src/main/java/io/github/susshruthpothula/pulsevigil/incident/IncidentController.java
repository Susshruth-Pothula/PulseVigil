package io.github.susshruthpothula.pulsevigil.incident;

import io.github.susshruthpothula.pulsevigil.common.Guests;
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

    @GetMapping("/api/incidents")
    public List<IncidentResponse> list(@RequestParam(defaultValue = "all") String status,
                                       @RequestParam(defaultValue = "" + IncidentService.DEFAULT_LIMIT) int limit,
                                       Authentication authentication) {
        return forViewer(service.list(parseStatus(status), limit), authentication);
    }

    @GetMapping("/api/incidents/{id}")
    public IncidentDetailResponse detail(@PathVariable long id, Authentication authentication) {
        IncidentDetailResponse found = service.detail(id);
        return Guests.isGuest(authentication) ? found.forGuest() : found;
    }

    @GetMapping("/api/monitors/{monitorId}/incidents")
    public List<IncidentResponse> forMonitor(@PathVariable long monitorId,
                                             @RequestParam(defaultValue = "" + IncidentService.DEFAULT_LIMIT) int limit,
                                             Authentication authentication) {
        return forViewer(service.forMonitor(monitorId, limit), authentication);
    }

    private static List<IncidentResponse> forViewer(List<IncidentResponse> found, Authentication authentication) {
        return Guests.isGuest(authentication) ? found.stream().map(IncidentResponse::forGuest).toList() : found;
    }

    private static StatusFilter parseStatus(String status) {
        for (StatusFilter filter : StatusFilter.values()) {
            if (filter.name().equalsIgnoreCase(status)) {
                return filter;
            }
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "status must be open, resolved or all");
    }

    @PostMapping("/api/incidents/{id}/acknowledge")
    public IncidentResponse acknowledge(@PathVariable long id, Authentication authentication) {
        return service.acknowledge(id, authentication.getName(), Instant.now());
    }
}
