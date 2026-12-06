package io.github.susshruthpothula.pulsevigil.live;

import io.github.susshruthpothula.pulsevigil.auth.SecurityConfig;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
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

/**
 * The dashboard's live connection at /ws/updates.
 * <p>
 * Browsers can't send an Authorization header when opening a WebSocket, and a token in the URL ends up
 * in logs, so the first message has to be {"type":"auth","token":"..."} with the same JWT the API uses.
 * Nothing is sent before that. A missing, wrong or late login closes the connection with 4001, and so
 * does the token expiring later on: the server closes it then, it doesn't wait for the client.
 * Messages after login are ignored.
 */
public class LiveUpdatesHandler extends TextWebSocketHandler implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(LiveUpdatesHandler.class);

    static final CloseStatus UNAUTHORIZED = new CloseStatus(4001, "Unauthorized");
    static final TextMessage READY = new TextMessage("{\"type\":\"ready\"}");

    private final Map<String, LiveSession> sessions = new ConcurrentHashMap<>();
    private final JwtDecoder jwtDecoder;
    private final JsonMapper jsonMapper;
    private final Duration authTimeout;
    private final int sendBufferLimit;
    private final Duration sendTimeLimit;
    private final Clock clock;
    private final ScheduledExecutorService timers =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("live-timers").daemon().factory());

    LiveUpdatesHandler(JwtDecoder jwtDecoder, JsonMapper jsonMapper, Duration authTimeout, int sendBufferLimit,
                       Duration sendTimeLimit, Clock clock) {
        this.jwtDecoder = jwtDecoder;
        this.jsonMapper = jsonMapper;
        this.authTimeout = authTimeout;
        this.sendBufferLimit = sendBufferLimit;
        this.sendTimeLimit = sendTimeLimit;
        this.clock = clock;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        // Tomcat applies these while reading, nothing has been read yet at this point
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
        Jwt jwt = authenticate(message.getPayload());
        if (jwt == null) {
            live.close(UNAUTHORIZED);
            return;
        }
        // the decoder allows a minute of clock skew, here the connection ends exactly at expiry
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

    // null if it's not a valid login. The token itself is never logged.
    private Jwt authenticate(String payload) {
        AuthMessage auth;
        try {
            auth = jsonMapper.readValue(payload, AuthMessage.class);
        } catch (RuntimeException e) {
            log.debug("Live login message could not be read");
            return null;
        }
        if (auth == null || !"auth".equals(auth.type()) || auth.token() == null || auth.token().isBlank()) {
            log.debug("Live connection sent something other than a login");
            return null;
        }
        Jwt jwt;
        try {
            jwt = jwtDecoder.decode(auth.token());
        } catch (JwtException e) {
            // only the type: the token must never end up in a log
            log.debug("Live login with an invalid token ({})", e.getClass().getSimpleName());
            return null;
        }
        // admins and viewers both see everything here, viewers can already read all of it through the API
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

    /** Passes an event (already JSON) to every logged-in connection on this instance. */
    public void broadcast(String json) {
        TextMessage message = new TextMessage(json);
        sessions.values().forEach(live -> live.sendIfAuthenticated(message));
    }

    int openConnections() {
        return sessions.size();
    }

    @Override
    public void destroy() {
        timers.shutdownNow();
    }

    record AuthMessage(String type, String token) {
    }
}
