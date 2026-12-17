package io.github.susshruthpothula.pulsevigil.live;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ScheduledFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

final class LiveSession {

    private static final Logger log = LoggerFactory.getLogger(LiveSession.class);

    static final CloseStatus TOO_SLOW = new CloseStatus(4002, "Too slow");

    private final WebSocketSession session;
    private final int bufferLimit;
    private final Duration sendTimeLimit;
    private final Clock clock;

    private final Deque<TextMessage> pending = new ArrayDeque<>();
    private int pendingBytes;
    private boolean draining;
    private Instant sendingSince;
    private boolean authenticated;
    private boolean closed;
    private ScheduledFuture<?> timer;
    private Runnable onClose;

    LiveSession(WebSocketSession session, int bufferLimit, Duration sendTimeLimit, Clock clock) {
        this.session = session;
        this.bufferLimit = bufferLimit;
        this.sendTimeLimit = sendTimeLimit;
        this.clock = clock;
    }

    String id() {
        return session.getId();
    }

    synchronized boolean isAuthenticated() {
        return authenticated;
    }

    synchronized void setTimer(ScheduledFuture<?> next) {
        if (timer != null) {
            timer.cancel(false);
        }
        if (closed) {
            next.cancel(false);
            return;
        }
        timer = next;
    }

    synchronized void authenticated(TextMessage ready, Instant expiresAt) {
        if (closed) {
            return;
        }
        if (!clock.instant().isBefore(expiresAt)) {
            close(LiveUpdatesHandler.UNAUTHORIZED);
            return;
        }
        enqueue(ready);
        authenticated = true;
    }

    synchronized boolean guest(TextMessage ready, Runnable releaseSlot) {
        if (closed) {
            return false;
        }
        onClose = releaseSlot;
        enqueue(ready);
        authenticated = !closed;
        return true;
    }

    synchronized void sendIfAuthenticated(TextMessage message) {
        if (authenticated) {
            enqueue(message);
        }
    }

    private void enqueue(TextMessage message) {
        if (closed) {
            return;
        }
        boolean stuck = sendingSince != null
                && Duration.between(sendingSince, clock.instant()).compareTo(sendTimeLimit) > 0;
        if (stuck || pendingBytes + message.getPayloadLength() > bufferLimit) {
            log.debug("Live connection {} can't keep up, closing it", id());
            close(TOO_SLOW);
            return;
        }
        pending.add(message);
        pendingBytes += message.getPayloadLength();
        if (!draining) {
            draining = true;
            Thread.ofVirtual().name("live-send-" + id()).start(this::drain);
        }
    }

    private void drain() {
        while (true) {
            TextMessage next;
            synchronized (this) {
                next = pending.poll();
                if (next == null || closed) {
                    draining = false;
                    sendingSince = null;
                    return;
                }
                sendingSince = clock.instant();
            }
            try {
                session.sendMessage(next);
            } catch (IOException | RuntimeException e) {
                log.debug("Could not send to live connection {}: {}", id(), e.getMessage());
                close(CloseStatus.SERVER_ERROR);
            }
            synchronized (this) {
                pendingBytes -= next.getPayloadLength();
                sendingSince = null;
            }
        }
    }

    synchronized void close(CloseStatus status) {
        if (closed) {
            return;
        }
        markClosed();
        Thread.ofVirtual().name("live-close-" + id()).start(() -> {
            try {
                session.close(status);
            } catch (IOException | RuntimeException e) {
                log.debug("Could not close live connection {}: {}", id(), e.getMessage());
            }
        });
    }

    synchronized void closed() {
        if (!closed) {
            markClosed();
        }
    }

    private void markClosed() {
        closed = true;
        authenticated = false;
        pending.clear();
        if (timer != null) {
            timer.cancel(false);
        }
        if (onClose != null) {
            Runnable release = onClose;
            onClose = null;
            release.run();
        }
    }
}
