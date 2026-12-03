package io.github.susshruthpothula.pulsevigil.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.function.DoubleSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class WebhookRetryPolicyTest {

    private static final Instant NOW = Instant.parse("2026-12-03T16:00:00Z");

    // 0.5 is the middle of the jitter range, so no jitter
    private final WebhookRetryPolicy policy = policy(() -> 0.5);

    @Test
    void defaultScheduleWithoutJitter() {
        assertThat(policy.nextAttempt(1, NOW, null)).contains(NOW.plus(Duration.ofSeconds(30)));
        assertThat(policy.nextAttempt(2, NOW, null)).contains(NOW.plus(Duration.ofMinutes(2)));
        assertThat(policy.nextAttempt(3, NOW, null)).contains(NOW.plus(Duration.ofMinutes(8)));
        assertThat(policy.nextAttempt(4, NOW, null)).contains(NOW.plus(Duration.ofMinutes(32)));
        // 128 minutes, capped at an hour
        assertThat(policy.nextAttempt(5, NOW, null)).contains(NOW.plus(Duration.ofHours(1)));
    }

    @Test
    void noMoreAttemptsAfterTheLastOne() {
        assertThat(policy.nextAttempt(6, NOW, null)).isEmpty();
        assertThat(policy.nextAttempt(7, NOW, Duration.ofSeconds(60))).isEmpty();
    }

    @Test
    void jitterStaysWithinTwentyPercent() {
        assertThat(policy(() -> 0.0).backoff(2)).isEqualTo(Duration.ofSeconds(96));    // 120 s - 20%
        assertThat(policy(() -> 0.9999).backoff(2)).isBetween(Duration.ofSeconds(143), Duration.ofSeconds(144));
    }

    @Test
    void jitterNeverGoesOverTheMaximum() {
        assertThat(policy(() -> 0.9999).backoff(5)).isEqualTo(Duration.ofHours(1));
        assertThat(policy(() -> 0.0).backoff(5)).isEqualTo(Duration.ofMinutes(48));
    }

    @Test
    void retryAfterWinsButIsKeptWithinLimits() {
        assertThat(policy.nextAttempt(1, NOW, Duration.ofSeconds(120))).contains(NOW.plusSeconds(120));
        assertThat(policy.nextAttempt(1, NOW, Duration.ofSeconds(5))).contains(NOW.plusSeconds(30));
        assertThat(policy.nextAttempt(1, NOW, Duration.ZERO)).contains(NOW.plusSeconds(30));
        assertThat(policy.nextAttempt(1, NOW, Duration.ofDays(2))).contains(NOW.plus(Duration.ofHours(1)));
    }

    @Test
    void retryAfterInSeconds() {
        assertThat(WebhookRetryPolicy.parseRetryAfter("120", NOW)).isEqualTo(Duration.ofSeconds(120));
        assertThat(WebhookRetryPolicy.parseRetryAfter(" 7 ", NOW)).isEqualTo(Duration.ofSeconds(7));
        assertThat(WebhookRetryPolicy.parseRetryAfter("99999999999999999999999", NOW)).isEqualTo(Duration.ofDays(1));
    }

    @Test
    void retryAfterAsAnHttpDate() {
        assertThat(WebhookRetryPolicy.parseRetryAfter("Thu, 03 Dec 2026 16:01:30 GMT", NOW))
                .isEqualTo(Duration.ofSeconds(90));
        // already passed
        assertThat(WebhookRetryPolicy.parseRetryAfter("Thu, 03 Dec 2026 15:00:00 GMT", NOW)).isEqualTo(Duration.ZERO);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "soon", "-5", "1.5", "2026-12-03T16:01:30Z"})
    void unreadableRetryAfterIsIgnored(String value) {
        assertThat(WebhookRetryPolicy.parseRetryAfter(value, NOW)).isNull();
    }

    @Test
    void missingRetryAfterIsIgnored() {
        assertThat(WebhookRetryPolicy.parseRetryAfter(null, NOW)).isNull();
    }

    @ParameterizedTest
    @ValueSource(ints = {408, 429, 500, 502, 503, 504, 599})
    void retryableStatuses(int status) {
        assertThat(WebhookRetryPolicy.isRetryableStatus(status)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(ints = {301, 302, 307, 400, 401, 403, 404, 405, 409, 410, 413, 422})
    void statusesNotWorthRetrying(int status) {
        assertThat(WebhookRetryPolicy.isRetryableStatus(status)).isFalse();
    }

    @Test
    void badSettingsStopStartup() {
        assertThatThrownBy(() -> new WebhookRetryPolicy(0, Duration.ofSeconds(30), 4, Duration.ofHours(1)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new WebhookRetryPolicy(6, Duration.ZERO, 4, Duration.ofHours(1)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new WebhookRetryPolicy(6, Duration.ofHours(2), 4, Duration.ofHours(1)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new WebhookRetryPolicy(6, Duration.ofSeconds(30), 0.5, Duration.ofHours(1)))
                .isInstanceOf(IllegalStateException.class);
    }

    private static WebhookRetryPolicy policy(DoubleSupplier random) {
        return new WebhookRetryPolicy(6, Duration.ofSeconds(30), 4, Duration.ofHours(1), random);
    }
}
