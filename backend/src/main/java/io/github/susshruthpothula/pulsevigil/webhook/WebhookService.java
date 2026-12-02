package io.github.susshruthpothula.pulsevigil.webhook;

import io.github.susshruthpothula.pulsevigil.common.NotFoundException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class WebhookService {

    static final String SECRET_START = "whsec_";
    static final int SECRET_BYTES = 32;

    private final WebhookRepository repository;
    private final SecureRandom random = new SecureRandom();

    public WebhookService(WebhookRepository repository) {
        this.repository = repository;
    }

    public List<WebhookResponse> list() {
        return repository.findAllByOrderByIdAsc().stream().map(WebhookResponse::from).toList();
    }

    public WebhookResponse get(long id) {
        return WebhookResponse.from(find(id));
    }

    @Transactional
    public CreatedWebhookResponse create(WebhookRequest request) {
        Webhook webhook = new Webhook(
                request.name().strip(),
                request.url().strip(),
                generateSecret(),
                request.enabledOrDefault(),
                request.reminderMinutes());
        return CreatedWebhookResponse.from(repository.save(webhook));
    }

    @Transactional
    public WebhookResponse update(long id, WebhookRequest request) {
        Webhook webhook = find(id);
        webhook.update(
                request.name().strip(),
                request.url().strip(),
                request.enabledOrDefault(),
                request.reminderMinutes());
        return WebhookResponse.from(repository.saveAndFlush(webhook));
    }

    @Transactional
    public void delete(long id) {
        repository.delete(find(id));
    }

    // "whsec_" + 32 random bytes as base64url without padding = 49 characters
    String generateSecret() {
        byte[] bytes = new byte[SECRET_BYTES];
        random.nextBytes(bytes);
        return SECRET_START + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private Webhook find(long id) {
        return repository.findById(id)
                .orElseThrow(() -> new NotFoundException("Webhook " + id + " not found"));
    }
}
