package io.github.susshruthpothula.pulsevigil.live;

import io.github.susshruthpothula.pulsevigil.auth.SecurityConfig;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.json.JsonMapper;

public class LiveUpdatesHandler extends TextWebSocketHandler implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(LiveUpdatesHandler.class);

    static final CloseStatus UNAUTHORIZED = new CloseStatus(4001, "Unauthorized");
    static final CloseStatus TOO_MANY_GUESTS = new CloseStatus(4003, "Too many guests");
    static final CloseStatus GUEST_TIME_LIMIT = new CloseStatus(4004, "Guest time limit");
    static final TextMessage READY = new TextMessage("{\"type\":\"ready\"}");

    private final Map<String, LiveSession> sessions = new ConcurrentHashMap<>();
    private final JwtDecoder jwtDecoder;
    private final JsonMapper jsonMapper;
    private final Duration authTimeout;
    private final int sendBufferLimit;
    private final Duration sendTimeLimit;
    private final Clock clock;
    private final boolean publicRead;
    private final int maxGuests;
    private final Semaphore guestSlots;
    private final Duration guestLifetime;
    private final ScheduledExecutorService timers =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("live-timers").daemon().factory());

    LiveUpdatesHandler(JwtDecoder jwtDecoder, JsonMapper jsonMapper, Duration authTimeout, int sendBufferLimit,
                       Duration sendTimeLimit, Clock clock, boolean publicRead, int maxGuests,
                       Duration guestLifetime) {
        if (maxGuests < 0) {
            throw new IllegalStateException("pulsevigil.live.max-guests can't be negative, was " + maxGuests);
        }
        if (!guestLifetime.isPositive()) {
            throw new IllegalStateException("pulsevigil.live.guest-lifetime must be positive, was " + guestLifetime);
        }
        this.jwtDecoder = jwtDecoder;
        this.jsonMapper = jsonMapper;
        this.authTimeout = authTimeout;
        this.sendBufferLimit = sendBufferLimit;
        this.sendTimeLimit = sendTimeLimit;
        this.clock = clock;
        this.publicRead = publicRead;
        this.maxGuests = maxGuests;
        this.guestSlots = new Semaphore(maxGuests);
        this.guestLifetime = guestLifetime;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        session.setTextMessageSizeLimit(LiveUpdatesConfig.MAX_INCOMING_MESSAGE_BYTES);
        session.setBinaryMessageSizeLimit(LiveUpdatesConfig.MAX_INCOMING_MESSAGE_BYTES);
        LiveSession live = new LiveSession(session, sendBufferLimit, sendTimeLimit, clock);
        sessions.put(session.getId(), live);
        live.setTimer(timers.schedule(() -> {
            log.debug("Live connection {} didn't log in in time", live.id());
            live.close(UNAUTHORIZED);
        }, authTimeout.toMillis(), TimeUnit.MILLISECONDS));
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        LiveSession live = sessions.get(session.getId());
        if (live == null || live.isAuthenticated()) {
            return;
        }
        AuthMessage login = read(message.getPayload());
        if (login != null && "guest".equals(login.type())) {
            joinAsGuest(live);
            return;
        }
        Jwt jwt = authenticate(login);
        if (jwt == null) {
            live.close(UNAUTHORIZED);
            return;
        }
        Duration left = Duration.between(clock.instant(), jwt.getExpiresAt());
        if (!left.isPositive()) {
            log.debug("Live connection {} sent an expired token", live.id());
            live.close(UNAUTHORIZED);
            return;
        }
        live.setTimer(timers.schedule(() -> {
            log.debug("Token for live connection {} expired", live.id());
            live.close(UNAUTHORIZED);
        }, left.toMillis(), TimeUnit.MILLISECONDS));
        live.authenticated(READY, jwt.getExpiresAt());
        log.debug("Live connection {} logged in as {}", live.id(), jwt.getSubject());
    }

    private void joinAsGuest(LiveSession live) {
        if (!publicRead) {
            log.debug("Live connection {} asked to watch as a guest, but public read is off", live.id());
            live.close(UNAUTHORIZED);
            return;
        }
        if (!guestSlots.tryAcquire()) {
            log.debug("Live connection {} turned away, all {} guest slots are taken", live.id(), maxGuests);
            live.close(TOO_MANY_GUESTS);
            return;
        }
        if (!live.guest(READY, guestSlots::release)) {
            guestSlots.release();
            return;
        }
        live.setTimer(timers.schedule(() -> {
            log.debug("Guest live connection {} reached its time limit", live.id());
            live.close(GUEST_TIME_LIMIT);
        }, guestLifetime.toMillis(), TimeUnit.MILLISECONDS));
        log.debug("Live connection {} is watching as a guest", live.id());
    }

    private AuthMessage read(String payload) {
        try {
            return jsonMapper.readValue(payload, AuthMessage.class);
        } catch (RuntimeException e) {
            log.debug("Live login message could not be read");
            return null;
        }
    }

    private Jwt authenticate(AuthMessage auth) {
        if (auth == null || !"auth".equals(auth.type()) || auth.token() == null || auth.token().isBlank()) {
            log.debug("Live connection sent something other than a login");
            return null;
        }
        Jwt jwt;
        try {
            jwt = jwtDecoder.decode(auth.token());
        } catch (JwtException e) {
            log.debug("Live login with an invalid token ({})", e.getClass().getSimpleName());
            return null;
        }
        if (jwt.getExpiresAt() == null || SecurityConfig.rolesToAuthorities(jwt).isEmpty()) {
            log.debug("Live login token has no expiry or no known role");
            return null;
        }
        return jwt;
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        LiveSession live = sessions.remove(session.getId());
        if (live != null) {
            live.closed();
        }
    }

    public void broadcast(String json) {
        TextMessage message = new TextMessage(json);
        sessions.values().forEach(live -> live.sendIfAuthenticated(message));
    }

    int openConnections() {
        return sessions.size();
    }

    int guestConnections() {
        return maxGuests - guestSlots.availablePermits();
    }

    @Override
    public void destroy() {
        timers.shutdownNow();
    }

    record AuthMessage(String type, String token) {
    }
}
