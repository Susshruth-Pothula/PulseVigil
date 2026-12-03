package io.github.susshruthpothula.pulsevigil.maintenance;

import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindowService.StatusFilter;
import jakarta.validation.Valid;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

// Viewers can read, only admins can change (the general /api/** rules in SecurityConfig).
@RestController
@RequestMapping("/api/maintenance-windows")
public class MaintenanceWindowController {

    private final MaintenanceWindowService service;

    public MaintenanceWindowController(MaintenanceWindowService service) {
        this.service = service;
    }

    /** Newest first. {@code status} is upcoming, active, ended or all; {@code limit} is 1-500. */
    @GetMapping
    public List<MaintenanceWindowResponse> list(
            @RequestParam(defaultValue = "all") String status,
            @RequestParam(defaultValue = "" + MaintenanceWindowService.DEFAULT_LIMIT) int limit) {
        return service.list(parseStatus(status), limit, Instant.now());
    }

    @GetMapping("/{id}")
    public MaintenanceWindowResponse get(@PathVariable long id) {
        return service.get(id, Instant.now());
    }

    @PostMapping
    public ResponseEntity<MaintenanceWindowResponse> create(@Valid @RequestBody MaintenanceWindowRequest request,
                                                            Authentication authentication) {
        MaintenanceWindowResponse created = service.create(request, authentication.getName(), Instant.now());
        return ResponseEntity.created(URI.create("/api/maintenance-windows/" + created.id())).body(created);
    }

    @PutMapping("/{id}")
    public MaintenanceWindowResponse update(@PathVariable long id,
                                            @Valid @RequestBody MaintenanceWindowRequest request) {
        return service.update(id, request, Instant.now());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable long id) {
        service.delete(id, Instant.now());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/end")
    public MaintenanceWindowResponse end(@PathVariable long id, Authentication authentication) {
        return service.end(id, authentication.getName(), Instant.now());
    }

    private static StatusFilter parseStatus(String status) {
        for (StatusFilter filter : StatusFilter.values()) {
            if (filter.name().equalsIgnoreCase(status)) {
                return filter;
            }
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "status must be upcoming, active, ended or all");
    }
}
