package io.github.susshruthpothula.pulsevigil.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;

// Runs against the same local Postgres as the other @SpringBootTest tests.
@SpringBootTest
class WebhookRepositoryTest {

    @Autowired
    private WebhookRepository webhooks;

    private final List<Long> created = new ArrayList<>();

    @AfterEach
    void tearDown() {
        created.forEach(id -> {
            if (webhooks.existsById(id)) {
                webhooks.deleteById(id);
            }
        });
    }

    @Test
    void savedWebhookComesBackTheSame() {
        Webhook saved = save(new Webhook("Team chat", "https://hooks.example.com/abc", "whsec_abc", true, 30));

        Webhook loaded = webhooks.findById(saved.getId()).orElseThrow();

        assertThat(loaded.getName()).isEqualTo("Team chat");
        assertThat(loaded.getUrl()).isEqualTo("https://hooks.example.com/abc");
        assertThat(loaded.getSecret()).isEqualTo("whsec_abc");
        assertThat(loaded.isEnabled()).isTrue();
        assertThat(loaded.getReminderMinutes()).isEqualTo(30);
        assertThat(loaded.getCreatedAt()).isEqualTo(saved.getCreatedAt());
        assertThat(loaded.getUpdatedAt()).isEqualTo(saved.getCreatedAt());
    }

    @Test
    void noReminderIsAllowed() {
        Webhook saved = save(new Webhook("No reminders", "https://example.com", "whsec_abc", true, null));

        assertThat(webhooks.findById(saved.getId()).orElseThrow().getReminderMinutes()).isNull();
    }

    @Test
    void reminderOutsideFiveMinutesToADayIsRejected() {
        assertThatThrownBy(() -> save(new Webhook("Too often", "https://example.com", "whsec_abc", true, 4)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> save(new Webhook("Too rare", "https://example.com", "whsec_abc", true, 1441)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void secretColumnFitsAGeneratedSecret() {
        String secret = new WebhookService(webhooks).generateSecret();

        Webhook saved = save(new Webhook("Real secret", "https://example.com", secret, true, null));

        assertThat(webhooks.findById(saved.getId()).orElseThrow().getSecret()).isEqualTo(secret);
    }

    @Test
    void listIsOrderedById() {
        Webhook first = save(new Webhook("First", "https://example.com/1", "whsec_1", true, null));
        Webhook second = save(new Webhook("Second", "https://example.com/2", "whsec_2", false, null));

        assertThat(webhooks.findAllByOrderByIdAsc())
                .extracting(Webhook::getId)
                .containsSubsequence(first.getId(), second.getId());
    }

    private Webhook save(Webhook webhook) {
        Webhook saved = webhooks.saveAndFlush(webhook);
        created.add(saved.getId());
        return saved;
    }
}
