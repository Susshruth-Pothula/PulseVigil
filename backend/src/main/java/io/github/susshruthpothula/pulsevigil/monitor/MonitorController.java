package io.github.susshruthpothula.pulsevigil.monitor;

import io.github.susshruthpothula.pulsevigil.common.Guests;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/monitors")
public class MonitorController {

    private final MonitorService service;

    public MonitorController(MonitorService service) {
        this.service = service;
    }

    @GetMapping
    public List<MonitorResponse> list(Authentication authentication) {
        List<MonitorResponse> found = service.list();
        return Guests.isGuest(authentication) ? found.stream().map(MonitorResponse::forGuest).toList() : found;
    }

    @GetMapping("/{id}")
    public MonitorResponse get(@PathVariable long id, Authentication authentication) {
        MonitorResponse found = service.get(id);
        return Guests.isGuest(authentication) ? found.forGuest() : found;
    }

    @PostMapping
    public ResponseEntity<MonitorResponse> create(@Valid @RequestBody MonitorRequest request) {
        MonitorResponse created = service.create(request);
        return ResponseEntity.created(URI.create("/api/monitors/" + created.id())).body(created);
    }

    @PutMapping("/{id}")
    public MonitorResponse update(@PathVariable long id, @Valid @RequestBody MonitorRequest request) {
        return service.update(id, request);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable long id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }
}
