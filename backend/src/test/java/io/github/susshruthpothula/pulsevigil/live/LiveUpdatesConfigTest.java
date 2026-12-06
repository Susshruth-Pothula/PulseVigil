package io.github.susshruthpothula.pulsevigil.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.lettuce.core.api.async.BaseRedisAsyncCommands;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;

class LiveUpdatesConfigTest {

    @Test
    void originsAreReadFromACommaSeparatedList() {
        assertThat(LiveUpdatesConfig.parseOrigins("")).isEmpty();
        assertThat(LiveUpdatesConfig.parseOrigins(" https://status.example , https://dash.example ,"))
                .containsExactly("https://status.example", "https://dash.example");
    }

    @Test
    void aWildcardOriginIsRefused() {
        assertThatThrownBy(() -> LiveUpdatesConfig.parseOrigins("*"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> LiveUpdatesConfig.parseOrigins("https://dash.example, https://*.example"))
                .isInstanceOf(IllegalStateException.class);
    }

    // agents publish their results but don't serve or listen
    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = {"pulsevigil.live.enabled=false", "pulsevigil.live.channel=" + InAnAgent.CHANNEL})
    class InAnAgent {

        // nobody else uses this one, so any subscriber would be this agent
        static final String CHANNEL = "pulsevigil:events:agent-test";

        @LocalServerPort
        private int port;

        @Test
        void onlyThePublisherIsThere(@Autowired ApplicationContext context) {
            assertThat(context.getBeansOfType(LiveEventPublisher.class)).hasSize(1);
            assertThat(context.getBeansOfType(LiveUpdatesHandler.class)).isEmpty();
            assertThat(context.getBeansOfType(LiveUpdatesConfig.class)).isEmpty();
        }

        // Spring Boot adds an empty listener container of its own, so ask Redis who is listening instead
        @Test
        void nothingSubscribesToTheChannel(@Autowired StringRedisTemplate redis) {
            assertThat(subscribers(redis, CHANNEL)).isZero();
        }

        @Test
        void theEndpointIsntThere() {
            assertThatThrownBy(() -> connect(port, null)).hasStackTraceContaining("404");
        }
    }

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = "pulsevigil.live.allowed-origins=https://dash.example")
    class WithAnAllowedOrigin {

        @LocalServerPort
        private int port;

        @Test
        void thatOriginCanConnect() throws Exception {
            WebSocketSession session = connect("https://dash.example");
            assertThat(session.isOpen()).isTrue();
            session.close();
        }

        @Test
        void otherOriginsStillCant() {
            assertThatThrownBy(() -> connect("https://evil.example")).hasStackTraceContaining("403");
        }

        private WebSocketSession connect(String origin) throws Exception {
            return LiveUpdatesConfigTest.connect(port, origin);
        }
    }

    // PUBSUB NUMSUB through Lettuce directly, Spring's generic execute can't read its reply
    @SuppressWarnings("unchecked")
    static long subscribers(StringRedisTemplate redis, String channel) {
        Map<byte[], Long> counts = redis.execute((RedisCallback<Map<byte[], Long>>) connection -> {
            var commands = (BaseRedisAsyncCommands<byte[], byte[]>) connection.getNativeConnection();
            try {
                return commands.pubsubNumsub(channel.getBytes(StandardCharsets.UTF_8)).get(5, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        return counts.values().stream().mapToLong(Long::longValue).sum();
    }

    private static WebSocketSession connect(int port, String origin) throws Exception {
        WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
        if (origin != null) {
            headers.add("Origin", origin);
        }
        return new StandardWebSocketClient()
                .execute(new TextWebSocketHandler(), headers,
                        URI.create("ws://localhost:" + port + LiveUpdatesConfig.PATH))
                .get(5, TimeUnit.SECONDS);
    }
}
