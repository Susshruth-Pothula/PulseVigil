package io.github.susshruthpothula.pulsevigil.auth;

import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// Only reachable by an admin who logged in with a password (see SecurityConfig),
// so there's always a JWT here.
@RestController
@RequestMapping("/api/api-keys")
public class ApiKeyController {

    private final ApiKeyService service;

    public ApiKeyController(ApiKeyService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<CreatedApiKeyResponse> create(@AuthenticationPrincipal Jwt jwt,
                                                        @Valid @RequestBody CreateApiKeyRequest request) {
        CreatedApiKeyResponse created = service.create(jwt.getSubject(), request);
        return ResponseEntity.created(URI.create("/api/api-keys/" + created.id())).body(created);
    }

    @GetMapping
    public List<ApiKeyResponse> list() {
        return service.list();
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> revoke(@PathVariable long id) {
        service.revoke(id);
        return ResponseEntity.noContent().build();
    }
}
