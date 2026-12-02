package io.github.susshruthpothula.pulsevigil.webhook;

import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// Admins only, reading included (see SecurityConfig).
@RestController
@RequestMapping("/api/webhooks")
public class WebhookController {

    private final WebhookService service;

    public WebhookController(WebhookService service) {
        this.service = service;
    }

    @GetMapping
    public List<WebhookResponse> list() {
        return service.list();
    }

    @GetMapping("/{id}")
    public WebhookResponse get(@PathVariable long id) {
        return service.get(id);
    }

    @PostMapping
    public ResponseEntity<CreatedWebhookResponse> create(@Valid @RequestBody WebhookRequest request) {
        CreatedWebhookResponse created = service.create(request);
        return ResponseEntity.created(URI.create("/api/webhooks/" + created.id())).body(created);
    }

    @PutMapping("/{id}")
    public WebhookResponse update(@PathVariable long id, @Valid @RequestBody WebhookRequest request) {
        return service.update(id, request);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable long id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }
}
