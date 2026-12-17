package io.github.susshruthpothula.pulsevigil.live;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistration;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import tools.jackson.databind.json.JsonMapper;

@Configuration
@EnableWebSocket
@ConditionalOnBooleanProperty("pulsevigil.live.enabled")
public class LiveUpdatesConfig implements WebSocketConfigurer {

    public static final String PATH = "/ws/updates";

    static final int MAX_INCOMING_MESSAGE_BYTES = 4096;

    private final JwtDecoder jwtDecoder;
    private final JsonMapper jsonMapper;
    private final String channel;
    private final List<String> allowedOrigins;
    private final Duration authTimeout;
    private final int sendBufferLimit;
    private final Duration sendTimeLimit;
    private final boolean publicRead;
    private final int maxGuests;
    private final Duration guestLifetime;

    public LiveUpdatesConfig(JwtDecoder jwtDecoder, JsonMapper jsonMapper,
                             @Value("${pulsevigil.live.channel}") String channel,
                             @Value("${pulsevigil.live.allowed-origins:}") String allowedOrigins,
                             @Value("${pulsevigil.live.auth-timeout}") Duration authTimeout,
                             @Value("${pulsevigil.live.send-buffer-limit}") int sendBufferLimit,
                             @Value("${pulsevigil.live.send-time-limit}") Duration sendTimeLimit,
                             @Value("${pulsevigil.public-read.enabled:false}") boolean publicRead,
                             @Value("${pulsevigil.live.max-guests}") int maxGuests,
                             @Value("${pulsevigil.live.guest-lifetime}") Duration guestLifetime) {
        this.jwtDecoder = jwtDecoder;
        this.jsonMapper = jsonMapper;
        this.channel = channel;
        this.allowedOrigins = parseOrigins(allowedOrigins);
        this.authTimeout = authTimeout;
        this.sendBufferLimit = sendBufferLimit;
        this.sendTimeLimit = sendTimeLimit;
        this.publicRead = publicRead;
        this.maxGuests = maxGuests;
        this.guestLifetime = guestLifetime;
    }

    static List<String> parseOrigins(String value) {
        List<String> origins = Arrays.stream(value.split(","))
                .map(String::strip)
                .filter(origin -> !origin.isEmpty())
                .toList();
        if (origins.stream().anyMatch(origin -> origin.contains("*"))) {
            throw new IllegalStateException("pulsevigil.live.allowed-origins can't contain a wildcard");
        }
        return origins;
    }

    @Bean
    LiveUpdatesHandler liveUpdatesHandler() {
        return new LiveUpdatesHandler(jwtDecoder, jsonMapper, authTimeout, sendBufferLimit, sendTimeLimit,
                Clock.systemUTC(), publicRead, maxGuests, guestLifetime);
    }

    @Bean
    MeterBinder liveConnectionsMetric(LiveUpdatesHandler handler) {
        return registry -> {
            Gauge.builder("pulsevigil.live.connections", handler, LiveUpdatesHandler::openConnections)
                    .description("Open live dashboard connections on this instance")
                    .register(registry);
            Gauge.builder("pulsevigil.live.guest.sessions", handler, LiveUpdatesHandler::guestConnections)
                    .description("Live dashboard connections watching as a guest on this instance")
                    .register(registry);
        };
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        WebSocketHandlerRegistration registration = registry.addHandler(liveUpdatesHandler(), PATH);
        if (!allowedOrigins.isEmpty()) {
            registration.setAllowedOrigins(allowedOrigins.toArray(String[]::new));
        }
    }

    @Bean
    RedisMessageListenerContainer liveEventsListener(RedisConnectionFactory connectionFactory,
                                                     LiveUpdatesHandler handler) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener(
                (message, pattern) -> handler.broadcast(new String(message.getBody(), StandardCharsets.UTF_8)),
                new ChannelTopic(channel));
        return container;
    }
}
