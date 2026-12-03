package io.github.susshruthpothula.pulsevigil.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class WebhookSignerTest {

    // worked out separately: HMAC-SHA256, key "whsec_test", message 1700000000.{"event":"incident.opened"}
    @Test
    void matchesAKnownSignature() {
        assertThat(WebhookSigner.sign("whsec_test", 1_700_000_000L, "{\"event\":\"incident.opened\"}"))
                .isEqualTo("sha256=bf638f65f48a13c3f916376108ace58be2fd0067770ffd2dfc528d2a86d857f1");
    }

    @Test
    void changingTheTimestampOrBodyChangesTheSignature() {
        String original = WebhookSigner.sign("whsec_test", 1_700_000_000L, "{}");

        assertThat(WebhookSigner.sign("whsec_test", 1_700_000_001L, "{}")).isNotEqualTo(original);
        assertThat(WebhookSigner.sign("whsec_test", 1_700_000_000L, "{ }")).isNotEqualTo(original);
        assertThat(WebhookSigner.sign("whsec_other", 1_700_000_000L, "{}")).isNotEqualTo(original);
    }
}
