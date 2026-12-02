package io.github.susshruthpothula.pulsevigil.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.susshruthpothula.pulsevigil.common.NotFoundException;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class WebhookServiceTest {

    private WebhookRepository repository;
    private WebhookService service;

    @BeforeEach
    void setUp() {
        repository = mock(WebhookRepository.class);
        service = new WebhookService(repository);
        when(repository.save(any(Webhook.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(repository.saveAndFlush(any(Webhook.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void createTrimsInputAndIsEnabledByDefault() {
        CreatedWebhookResponse created = service.create(
                new WebhookRequest("  Team chat  ", " https://hooks.example.com/abc ", null, null));

        assertThat(created.name()).isEqualTo("Team chat");
        assertThat(created.url()).isEqualTo("https://hooks.example.com/abc");
        assertThat(created.enabled()).isTrue();
        assertThat(created.reminderMinutes()).isNull();
    }

    @Test
    void createKeepsReminderAndDisabledFlag() {
        CreatedWebhookResponse created = service.create(
                new WebhookRequest("Pager", "https://pager.example.com", false, 30));

        assertThat(created.enabled()).isFalse();
        assertThat(created.reminderMinutes()).isEqualTo(30);
    }

    @Test
    void secretIsWhsecPlusBase64urlOf32Bytes() {
        String secret = service.create(new WebhookRequest("Hook", "https://example.com", null, null)).secret();

        assertThat(secret).startsWith("whsec_").hasSize(49).matches("whsec_[A-Za-z0-9_-]{43}");
    }

    @Test
    void everyWebhookGetsItsOwnSecret() {
        String first = service.create(new WebhookRequest("One", "https://example.com", null, null)).secret();
        String second = service.create(new WebhookRequest("Two", "https://example.com", null, null)).secret();

        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void updateChangesSettingsButKeepsTheSecret() {
        Webhook existing = new Webhook("Old", "https://old.example.com", "whsec_original", true, 15);
        when(repository.findById(1L)).thenReturn(Optional.of(existing));

        WebhookResponse updated = service.update(1L,
                new WebhookRequest(" New ", " https://new.example.com ", false, null));

        assertThat(updated.name()).isEqualTo("New");
        assertThat(updated.url()).isEqualTo("https://new.example.com");
        assertThat(updated.enabled()).isFalse();
        assertThat(updated.reminderMinutes()).isNull();
        assertThat(existing.getSecret()).isEqualTo("whsec_original");
    }

    @Test
    void unknownWebhookIsNotFound() {
        when(repository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(99L)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.update(99L, new WebhookRequest("X", "https://example.com", null, null)))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.delete(99L)).isInstanceOf(NotFoundException.class);
        verify(repository, never()).delete(any());
    }

    @Test
    void deleteRemovesTheWebhook() {
        Webhook existing = new Webhook("Hook", "https://example.com", "whsec_x", true, null);
        when(repository.findById(3L)).thenReturn(Optional.of(existing));

        service.delete(3L);

        verify(repository).delete(existing);
    }

    @Test
    void secretAndUrlStayOutOfToString() {
        Webhook webhook = new Webhook("Hook", "https://hooks.example.com/T0KEN", "whsec_topsecret", true, null);
        CreatedWebhookResponse created = CreatedWebhookResponse.from(webhook);
        WebhookResponse response = WebhookResponse.from(webhook);

        assertThat(webhook.toString()).contains("Hook").doesNotContain("whsec_topsecret").doesNotContain("T0KEN");
        assertThat(created.toString()).contains("Hook").doesNotContain("whsec_topsecret").doesNotContain("T0KEN");
        assertThat(response.toString()).contains("Hook").doesNotContain("T0KEN");
    }
}
