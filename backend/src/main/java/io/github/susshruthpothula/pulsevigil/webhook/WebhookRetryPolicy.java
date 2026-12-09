package io.github.susshruthpothula.pulsevigil.webhook;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;

final class WebhookRetryPolicy {

    static final double JITTER = 0.2;

    private final int maxAttempts;
    private final Duration initialDelay;
    private final double multiplier;
    private final Duration maxDelay;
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

    static boolean isRetryableStatus(int status) {
        return status == 408 || status == 429 || (status >= 500 && status <= 599);
    }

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

    static Duration parseRetryAfter(String value, Instant now) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.strip();
        if (trimmed.chars().allMatch(Character::isDigit)) {
            try {
                return Duration.ofSeconds(Long.parseLong(trimmed));
            } catch (NumberFormatException e) {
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
