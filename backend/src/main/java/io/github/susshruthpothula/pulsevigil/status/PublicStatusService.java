package io.github.susshruthpothula.pulsevigil.status;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class PublicStatusService {

    private record Snapshot(PublicStatus status, Instant expiresAt) {
    }

    private final PublicStatusBuilder builder;
    private final Duration ttl;
    private final Clock clock;
    private final ReentrantLock refresh = new ReentrantLock();
    private volatile Snapshot snapshot;

    @Autowired
    public PublicStatusService(PublicStatusBuilder builder, @Value("${pulsevigil.status-page.cache}") Duration ttl) {
        this(builder, ttl, Clock.systemUTC());
    }

    PublicStatusService(PublicStatusBuilder builder, Duration ttl, Clock clock) {
        if (ttl.isNegative()) {
            throw new IllegalStateException("pulsevigil.status-page.cache can't be negative, was " + ttl);
        }
        this.builder = builder;
        this.ttl = ttl;
        this.clock = clock;
    }

    public PublicStatus current() {
        Snapshot cached = snapshot;
        if (isFresh(cached, clock.instant())) {
            return cached.status();
        }
        refresh.lock();
        try {
            cached = snapshot;
            Instant now = clock.instant();
            if (isFresh(cached, now)) {
                return cached.status();
            }
            PublicStatus built = builder.build(now);
            snapshot = new Snapshot(built, now.plus(ttl));
            return built;
        } finally {
            refresh.unlock();
        }
    }

    public Duration ttl() {
        return ttl;
    }

    private static boolean isFresh(Snapshot cached, Instant now) {
        return cached != null && now.isBefore(cached.expiresAt());
    }
}
