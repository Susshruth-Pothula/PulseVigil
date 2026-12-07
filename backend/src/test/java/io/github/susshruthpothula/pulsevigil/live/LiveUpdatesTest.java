package io.github.susshruthpothula.pulsevigil.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import io.github.susshruthpothula.pulsevigil.auth.ApiKeyService;
import io.github.susshruthpothula.pulsevigil.auth.CreateApiKeyRequest;
import io.github.susshruthpothula.pulsevigil.auth.Role;
import io.github.susshruthpothula.pulsevigil.auth.TokenService;
import io.github.susshruthpothula.pulsevigil.auth.User;
import io.github.susshruthpothula.pulsevigil.auth.UserRepository;
import io.github.susshruthpothula.pulsevigil.check.CheckJob;
import io.github.susshruthpothula.pulsevigil.check.CheckOutcome;
import io.github.susshruthpothula.pulsevigil.check.CheckResultService;
import io.github.susshruthpothula.pulsevigil.incident.Incident;
import io.github.susshruthpothula.pulsevigil.incident.IncidentRepository;
import io.github.susshruthpothula.pulsevigil.incident.IncidentService;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRequest;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorResponse;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorService;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import java.io.IOException;
import java.net.URI;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;

// A real server and real WebSocket clients, with events going through the local Redis.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "pulsevigil.live.auth-timeout=1s")
class LiveUpdatesTest {

    private static final Duration WAIT = Duration.ofSeconds(5);
    private static final int TOO_BIG = 1009;

    @LocalServerPort
    private int port;

    @Autowired
    private TokenService tokens;

    @Autowired
    private JwtEncoder jwtEncoder;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private MonitorService monitorService;

    @Autowired
    private MonitorRepository monitors;

    @Autowired
    private CheckResultService checkResults;

    @Autowired
    private IncidentService incidentService;

    @Autowired
    private IncidentRepository incidents;

    @Autowired
    private TransactionTemplate transactions;

    @Value("${pulsevigil.live.channel}")
    private String channel;

    private final List<TestClient> clients = new ArrayList<>();
    @Autowired
    private LiveUpdatesHandler handler;

    @Autowired
    private UserRepository users;

    @Autowired
    private ApiKeyService apiKeys;

    private final List<Long> createdMonitors = new ArrayList<>();
    private final List<Long> createdUsers = new ArrayList<>();

    @AfterEach
    void tearDown() throws IOException {
        for (TestClient client : clients) {
            if (client.session.isOpen()) {
                client.session.close();
            }
        }
        // results and incidents go with the monitor through ON DELETE CASCADE
        createdMonitors.stream().filter(monitors::existsById).forEach(monitors::deleteById);
        // their API keys go with them
        users.deleteAllById(createdUsers);
    }

    // --- logging in ---

    @Test
    void aViewerCanLogIn() throws Exception {
        TestClient client = connect(null);
        client.send(auth(tokens.issue("live-viewer", Role.VIEWER).value()));

        assertThat(client.next()).isEqualTo("{\"type\":\"ready\"}");
    }

    @Test
    void anAdminCanLogIn() throws Exception {
        loggedIn(tokens.issue("live-admin", Role.ADMIN).value());
    }

    @Test
    void aWrongTokenIsRefused() throws Exception {
        assertRefused(auth("not-a-token"));
    }

    @Test
    void aTokenSignedWithAnotherKeyIsRefused() throws Exception {
        byte[] otherKey = new byte[32];
        new SecureRandom().nextBytes(otherKey);
        JwtEncoder other = new NimbusJwtEncoder(new ImmutableSecret<>(new SecretKeySpec(otherKey, "HmacSHA256")));
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

        assertRefused(auth(token(other, now, now.plusSeconds(3600), List.of("ADMIN"))));
    }

    @Test
    void aTokenWithoutAKnownRoleIsRefused() throws Exception {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

        assertRefused(auth(token(jwtEncoder, now, now.plusSeconds(3600), List.of("SUPERUSER"))));
    }

    @Test
    void somethingOtherThanALoginIsRefused() throws Exception {
        String token = tokens.issue("live-viewer", Role.VIEWER).value();

        assertRefused("{\"type\":\"subscribe\",\"token\":\"" + token + "\"}");
        assertRefused("{\"type\":\"auth\"}");
        assertRefused("not json");
        assertRefused("[1, 2]");
    }

    // API keys are for scripts, the live connection only takes a login token (also not from the handshake header)
    @Test
    void anApiKeyIsRefused() throws Exception {
        User owner = users.save(new User("live-key-owner", "not-a-real-hash", Role.ADMIN));
        createdUsers.add(owner.getId());
        String key = apiKeys.create(owner.getUsername(), new CreateApiKeyRequest("live test", Role.ADMIN)).key();

        WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
        headers.add("X-API-Key", key);
        TestClient client = connectWith(headers);
        client.send(auth(key));

        assertThat(client.awaitClose().getCode()).isEqualTo(LiveUpdatesHandler.UNAUTHORIZED.getCode());
        assertThat(client.messages).isEmpty();
    }

    @Test
    void notLoggingInInTimeClosesTheConnection() throws Exception {
        TestClient client = connect(null);

        assertThat(client.awaitClose().getCode()).isEqualTo(LiveUpdatesHandler.UNAUTHORIZED.getCode());
        assertThat(client.messages).isEmpty();
    }

    // the JWT decoder allows a minute of clock skew, the live connection doesn't
    @Test
    void anExpiredTokenIsRefusedEvenWithinTheDecodersClockSkew() throws Exception {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

        assertRefused(auth(token(jwtEncoder, now.minusSeconds(3600), now.minusSeconds(10), List.of("ADMIN"))));
    }

    @Test
    void theServerClosesTheConnectionWhenTheTokenExpires() throws Exception {
        Instant expiresAt = Instant.now().truncatedTo(ChronoUnit.SECONDS).plusSeconds(2);
        TestClient client = loggedIn(token(jwtEncoder, expiresAt.minusSeconds(3600), expiresAt, List.of("VIEWER")));

        // the client does nothing, the server closes it
        CloseStatus status = client.awaitClose();

        assertThat(status.getCode()).isEqualTo(LiveUpdatesHandler.UNAUTHORIZED.getCode());
        assertThat(Instant.now()).isAfterOrEqualTo(expiresAt);
    }

    @Test
    void messagesAfterLoginAreIgnored() throws Exception {
        TestClient client = loggedIn(viewerToken());
        client.send("{\"type\":\"whatever\"}");
        client.send(auth("not-a-token"));

        String event = "{\"type\":\"test.event\",\"n\":1}";
        redis.convertAndSend(channel, event);

        assertThat(client.nextMatching(event::equals)).isEqualTo(event);
        assertThat(client.session.isOpen()).isTrue();
    }

    // the handler forgets connections however they end: by the client, refused, or closed for expiry
    @Test
    void closedConnectionsAreForgotten() throws Exception {
        awaitOpenConnections(0);
        TestClient leaving = loggedIn(viewerToken());
        TestClient refused = connect(null);
        Instant expiresAt = Instant.now().truncatedTo(ChronoUnit.SECONDS).plusSeconds(2);
        TestClient expiring = loggedIn(token(jwtEncoder, expiresAt.minusSeconds(3600), expiresAt, List.of("VIEWER")));
        assertThat(handler.openConnections()).isEqualTo(3);

        leaving.session.close();
        refused.send(auth("not-a-token"));
        refused.awaitClose();
        expiring.awaitClose();

        awaitOpenConnections(0);
    }

    // --- what comes in from clients ---

    @Test
    void anOversizedMessageIsRefusedBeforeLogin() throws Exception {
        TestClient client = connect(null);
        client.send("x".repeat(LiveUpdatesConfig.MAX_INCOMING_MESSAGE_BYTES + 1));

        assertThat(client.awaitClose().getCode()).isEqualTo(TOO_BIG);
    }

    @Test
    void anOversizedMessageIsRefusedAfterLogin() throws Exception {
        TestClient client = loggedIn(viewerToken());
        client.send("x".repeat(LiveUpdatesConfig.MAX_INCOMING_MESSAGE_BYTES + 1));

        assertThat(client.awaitClose().getCode()).isEqualTo(TOO_BIG);
    }

    @Test
    void aLoginMessageUnderTheLimitIsFine() throws Exception {
        // padded close to the limit, so the limit isn't accidentally much lower than intended
        String token = viewerToken();
        String padding = " ".repeat(LiveUpdatesConfig.MAX_INCOMING_MESSAGE_BYTES - auth(token).length() - 10);
        TestClient client = connect(null);
        client.send(auth(token) + padding);

        assertThat(client.next()).isEqualTo("{\"type\":\"ready\"}");
    }

    // --- origins ---

    @Test
    void anotherSiteCantOpenTheConnection() {
        assertThatThrownBy(() -> connect("https://evil.example"))
                .hasStackTraceContaining("403");
    }

    @Test
    void thePagesOwnOriginCanOpenIt() throws Exception {
        TestClient client = connect("http://localhost:" + port);
        client.send(auth(viewerToken()));

        assertThat(client.next()).isEqualTo("{\"type\":\"ready\"}");
    }

    // --- events ---

    @Test
    void eventsPublishedToRedisReachLoggedInClients() throws Exception {
        TestClient first = loggedIn(viewerToken());
        TestClient second = loggedIn(tokens.issue("live-admin", Role.ADMIN).value());

        String event = "{\"type\":\"test.event\",\"n\":2}";
        redis.convertAndSend(channel, event);

        assertThat(first.nextMatching(event::equals)).isEqualTo(event);
        assertThat(second.nextMatching(event::equals)).isEqualTo(event);
    }

    // the other side of the agent test: here the backend does listen (so that check can't pass by accident)
    @Test
    void theBackendSubscribesToTheChannel() {
        assertThat(LiveUpdatesConfigTest.subscribers(redis, channel)).isPositive();
    }

    @Test
    void nothingIsSentBeforeLogin() throws Exception {
        TestClient watcher = loggedIn(viewerToken());
        TestClient waiting = connect(null);

        String event = "{\"type\":\"test.event\",\"n\":3}";
        redis.convertAndSend(channel, event);
        // once the logged-in one has it, the broadcast is done
        watcher.nextMatching(event::equals);
        waiting.send(auth(viewerToken()));

        assertThat(waiting.next()).isEqualTo("{\"type\":\"ready\"}");
        assertThat(waiting.messages.poll(300, TimeUnit.MILLISECONDS)).isNull();
    }

    @Test
    void monitorChangesReachDashboardsThroughRedis() throws Exception {
        TestClient client = loggedIn(viewerToken());

        MonitorResponse created = monitorService.create(request("Live test"));
        createdMonitors.add(created.id());

        String event = client.nextMatching(monitorEvent(created.id()));
        assertThat(JsonPath.<String>read(event, "$.type")).isEqualTo("monitor.changed");
        assertThat(JsonPath.<String>read(event, "$.change")).isEqualTo("CREATED");

        monitorService.delete(created.id());
        assertThat(JsonPath.<String>read(client.nextMatching(monitorEvent(created.id())), "$.change"))
                .isEqualTo("DELETED");
    }

    @Test
    void aRolledBackChangeSendsNothing() throws Exception {
        TestClient client = loggedIn(viewerToken());

        Long rolledBack = transactions.execute(status -> {
            MonitorResponse created = monitorService.create(request("Rolled back"));
            status.setRollbackOnly();
            return created.id();
        });
        MonitorResponse committed = monitorService.create(request("Committed"));
        createdMonitors.add(committed.id());

        // events arrive in order, so once the committed one is here the rolled back one would have been too
        String first = client.nextMatching(monitorEvent(rolledBack).or(monitorEvent(committed.id())));
        assertThat(JsonPath.<Integer>read(first, "$.monitorId").longValue()).isEqualTo(committed.id());
        assertThat(monitors.existsById(rolledBack)).isFalse();
    }

    @Test
    void checkResultsReachDashboards() throws Exception {
        TestClient client = loggedIn(viewerToken());
        MonitorResponse monitor = monitorService.create(request("Checked"));
        createdMonitors.add(monitor.id());
        Instant checkedAt = Instant.now();

        checkResults.record(new CheckJob(monitor.id(), MonitorType.HTTP, "https://example.com", 5000, null,
                checkedAt), "eu-test", checkedAt, CheckOutcome.down(120, 503, "Service unavailable"));

        String event = client.nextMatching(json -> json.contains("\"check.result\"")
                && JsonPath.<Integer>read(json, "$.monitorId").longValue() == monitor.id());
        Map<String, Object> fields = JsonPath.read(event, "$");
        assertThat(fields).containsEntry("region", "eu-test")
                .containsEntry("status", "DOWN")
                .containsEntry("responseTimeMs", 120)
                .containsKey("checkedAt");
        // the error text isn't sent, dashboards fetch it from the API
        assertThat(event).doesNotContain("Service unavailable");
    }

    @Test
    void incidentChangesReachDashboards() throws Exception {
        TestClient client = loggedIn(viewerToken());
        MonitorResponse monitor = monitorService.create(request("Incident"));
        createdMonitors.add(monitor.id());
        Incident incident = incidents.save(new Incident(monitor.id(), Instant.now(), 2, 2, "Connection refused"));

        incidentService.acknowledge(incident.getId(), "live-admin", Instant.now());

        String event = client.nextMatching(json -> json.contains("\"incident.changed\"")
                && JsonPath.<Integer>read(json, "$.incidentId").longValue() == incident.getId());
        assertThat(JsonPath.<String>read(event, "$.change")).isEqualTo("ACKNOWLEDGED");
        assertThat(JsonPath.<Integer>read(event, "$.monitorId").longValue()).isEqualTo(monitor.id());
    }

    // --- helpers ---

    private void assertRefused(String loginMessage) throws Exception {
        TestClient client = connect(null);
        client.send(loginMessage);

        assertThat(client.awaitClose().getCode()).isEqualTo(LiveUpdatesHandler.UNAUTHORIZED.getCode());
        assertThat(client.messages).isEmpty();
    }

    private TestClient loggedIn(String token) throws Exception {
        TestClient client = connect(null);
        client.send(auth(token));
        assertThat(client.next()).isEqualTo("{\"type\":\"ready\"}");
        return client;
    }

    private void awaitOpenConnections(int expected) throws InterruptedException {
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (handler.openConnections() != expected && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertThat(handler.openConnections()).isEqualTo(expected);
    }

    private TestClient connect(String origin) throws Exception {
        WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
        if (origin != null) {
            headers.add("Origin", origin);
        }
        return connectWith(headers);
    }

    private TestClient connectWith(WebSocketHttpHeaders headers) throws Exception {
        TestClient client = new TestClient();
        client.session = new StandardWebSocketClient()
                .execute(client, headers, URI.create("ws://localhost:" + port + LiveUpdatesConfig.PATH))
                .get(WAIT.toSeconds(), TimeUnit.SECONDS);
        clients.add(client);
        return client;
    }

    private String viewerToken() {
        return tokens.issue("live-viewer", Role.VIEWER).value();
    }

    private static String auth(String token) {
        return "{\"type\":\"auth\",\"token\":\"" + token + "\"}";
    }

    private static String token(JwtEncoder encoder, Instant issuedAt, Instant expiresAt, List<String> roles) {
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("pulsevigil")
                .subject("live-test")
                .issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .claim("roles", roles)
                .build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    private static MonitorRequest request(String name) {
        return new MonitorRequest(name, MonitorType.HTTP, "https://example.com", 60, 5000, null, false, null);
    }

    private static Predicate<String> monitorEvent(long id) {
        return json -> json.contains("\"monitor.changed\"")
                && JsonPath.<Integer>read(json, "$.monitorId").longValue() == id;
    }

    static final class TestClient extends TextWebSocketHandler {

        final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        final CompletableFuture<CloseStatus> closed = new CompletableFuture<>();
        WebSocketSession session;

        @Override
        protected void handleTextMessage(WebSocketSession session, TextMessage message) {
            messages.add(message.getPayload());
        }

        @Override
        public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
            closed.complete(status);
        }

        void send(String text) throws IOException {
            session.sendMessage(new TextMessage(text));
        }

        String next() throws InterruptedException {
            String message = messages.poll(WAIT.toMillis(), TimeUnit.MILLISECONDS);
            assertThat(message).as("a message within %s", WAIT).isNotNull();
            return message;
        }

        // skips anything else, e.g. events from other tests that are still on their way
        String nextMatching(Predicate<String> wanted) throws InterruptedException {
            long deadline = System.nanoTime() + WAIT.toNanos();
            while (System.nanoTime() < deadline) {
                String message = messages.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
                if (message != null && wanted.test(message)) {
                    return message;
                }
            }
            throw new AssertionError("No matching message within " + WAIT);
        }

        CloseStatus awaitClose() throws Exception {
            return closed.get(WAIT.toSeconds(), TimeUnit.SECONDS);
        }
    }
}
