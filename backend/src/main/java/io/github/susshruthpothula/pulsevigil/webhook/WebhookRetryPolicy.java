package io.github.susshruthpothula.pulsevigil.webhook;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;

/**
 * When to try a failed delivery again.
 *
 * <p>After attempt {@code n} fails, the next one waits {@code initialDelay * multiplier^(n-1)}, at most
 * {@code maxDelay}, moved randomly by up to ±20% so deliveries that failed together don't all come back at
 * the same moment. With the defaults (6 attempts, 30s, x4, 1h) that's about 30s, 2m, 8m, 32m and 1h.
 * A {@code Retry-After} from the receiver (on 429 and 503) is used instead, kept between
 * {@code initialDelay} and {@code maxDelay}.
 */
final class WebhookRetryPolicy {

    static final double JITTER = 0.2;

    private final int maxAttempts;
    private final Duration initialDelay;
    private final double multiplier;
    private final Duration maxDelay;
    // 0 <= value < 1; tests pass 0.5, which means no jitter
    private final DoubleSupplier random;

    WebhookRetryPolicy(int maxAttempts, Duration initialDelay, double multiplier, Duration maxDelay) {
        this(maxAttempts, initialDelay, multiplier, maxDelay, () -> ThreadLocalRandom.current().nextDouble());
    }

    WebhookRetryPolicy(int maxAttempts, Duration initialDelay, double multiplier, Duration maxDelay,
                       DoubleSupplier random) {
        if (maxAttempts < 1) {
            throw new IllegalStateException("pulsevigil.webhooks.retry.max-attempts must be at least 1");
        }
        if (initialDelay.isNegative() || initialDelay.isZero() || maxDelay.compareTo(initialDelay) < 0) {
            throw new IllegalStateException("pulsevigil.webhooks.retry delays must be positive, max >= initial");
        }
        if (multiplier < 1) {
            throw new IllegalStateException("pulsevigil.webhooks.retry.multiplier must be at least 1");
        }
        this.maxAttempts = maxAttempts;
        this.initialDelay = initialDelay;
        this.multiplier = multiplier;
        this.maxDelay = maxDelay;
        this.random = random;
    }

    int maxAttempts() {
        return maxAttempts;
    }

    /** 408 and 429 (wait and try again) and 5xx (may pass). Other codes won't change by retrying. */
    static boolean isRetryableStatus(int status) {
        return status == 408 || status == 429 || (status >= 500 && status <= 599);
    }

    /**
     * When to try again after {@code attemptsSoFar} attempts, or empty if that was the last one.
     * {@code retryAfter} is the receiver's own wait, or null.
     */
    Optional<Instant> nextAttempt(int attemptsSoFar, Instant now, Duration retryAfter) {
        if (attemptsSoFar >= maxAttempts) {
            return Optional.empty();
        }
        Duration delay = retryAfter != null ? clamp(retryAfter) : backoff(attemptsSoFar);
        return Optional.of(now.plus(delay));
    }

    Duration backoff(int attemptsSoFar) {
        double base = initialDelay.toMillis() * Math.pow(multiplier, Math.max(0, attemptsSoFar - 1));
        double capped = Math.min(base, maxDelay.toMillis());
        double jittered = capped * (1 + JITTER * (2 * random.getAsDouble() - 1));
        return Duration.ofMillis(Math.round(Math.min(jittered, maxDelay.toMillis())));
    }

    private Duration clamp(Duration delay) {
        if (delay.compareTo(initialDelay) < 0) {
            return initialDelay;
        }
        return delay.compareTo(maxDelay) > 0 ? maxDelay : delay;
    }

    /**
     * Retry-After is either seconds ("120") or an HTTP date ("Wed, 03 Dec 2026 16:30:00 GMT").
     * Returns null when it's missing or can't be read, then the normal backoff is used.
     */
    static Duration parseRetryAfter(String value, Instant now) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.strip();
        if (trimmed.chars().allMatch(Character::isDigit)) {
            try {
                return Duration.ofSeconds(Long.parseLong(trimmed));
            } catch (NumberFormatException e) {
                // more digits than fit in a long, treat it as "a very long time"
                return Duration.ofDays(1);
            }
        }
        try {
            Instant at = ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            Duration wait = Duration.between(now, at);
            return wait.isNegative() ? Duration.ZERO : wait;
        } catch (DateTimeException e) {
            return null;
        }
    }
}
