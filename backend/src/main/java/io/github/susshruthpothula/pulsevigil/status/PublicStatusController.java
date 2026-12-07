package io.github.susshruthpothula.pulsevigil.status;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/public")
public class PublicStatusController {

    private final PublicStatusService service;

    public PublicStatusController(PublicStatusService service) {
        this.service = service;
    }

    @GetMapping("/status")
    public ResponseEntity<PublicStatus> status() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(service.ttl()).cachePublic())
                .body(service.current());
    }
}
