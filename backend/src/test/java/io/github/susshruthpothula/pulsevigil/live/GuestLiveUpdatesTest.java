package io.github.susshruthpothula.pulsevigil.live;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.susshruthpothula.pulsevigil.auth.Role;
import io.github.susshruthpothula.pulsevigil.auth.TokenService;
import io.github.susshruthpothula.pulsevigil.live.LiveUpdatesTest.TestClient;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "pulsevigil.public-read.enabled=true",
        "pulsevigil.live.max-guests=2",
        "pulsevigil.live.guest-lifetime=3s",
        "pulsevigil.live.auth-timeout=1s"})
class GuestLiveUpdatesTest {

    private static final Duration WAIT = Duration.ofSeconds(5);
    private static final String GUEST = "{\"type\":\"guest\"}";
    private static final String READY = "{\"type\":\"ready\"}";

    @LocalServerPort
    private int port;

    @Autowired
    private LiveUpdatesHandler handler;

    @Autowired
    private TokenService tokens;

    @Autowired
    private StringRedisTemplate redis;

    @Value("${pulsevigil.live.channel}")
    private String channel;

    private final List<TestClient> clients = new CopyOnWriteArrayList<>();

    @AfterEach
    void tearDown() throws Exception {
        for (TestClient client : clients) {
            if (client.session.isOpen()) {
                client.session.close();
            }
        }
        awaitGuests(0);
    }

    @Test
    void aGuestGetsReadyAndTheSameRefetchSignals() throws Exception {
        TestClient guest = guest();
        String event = "{\"type\":\"monitor.changed\",\"monitorId\":7,\"change\":\"UPDATED\"}";

        redis.convertAndSend(channel, event);

        assertThat(guest.nextMatching(event::equals)).isEqualTo(event);
        assertThat(handler.guestConnections()).isEqualTo(1);
    }

    @Test
    void theGuestAfterTheLastSlotIsTurnedAway() throws Exception {
        guest();
        guest();

        TestClient third = connect();
        third.send(GUEST);

        assertThat(third.awaitClose().getCode()).isEqualTo(LiveUpdatesHandler.TOO_MANY_GUESTS.getCode());
        assertThat(third.messages).isEmpty();
        assertThat(handler.guestConnections()).isEqualTo(2);
    }

    @Test
    void signedInUsersDontNeedAGuestSlot() throws Exception {
        guest();
        guest();

        TestClient viewer = connect();
        viewer.send("{\"type\":\"auth\",\"token\":\"" + tokens.issue("someone", Role.VIEWER).value() + "\"}");

        assertThat(viewer.next()).isEqualTo(READY);
        assertThat(handler.guestConnections()).isEqualTo(2);
    }

    @Test
    void aGuestWhoLeavesGivesTheSlotBack() throws Exception {
        TestClient leaving = guest();
        guest();

        leaving.session.close();
        awaitGuests(1);

        guest();
        assertThat(handler.guestConnections()).isEqualTo(2);
    }

    @Test
    void guestsAreClosedAfterTheirTimeLimitAndGiveTheSlotBack() throws Exception {
        Instant joined = Instant.now();
        TestClient guest = guest();

        CloseStatus status = guest.closed.get(8, TimeUnit.SECONDS);

        assertThat(status.getCode()).isEqualTo(LiveUpdatesHandler.GUEST_TIME_LIMIT.getCode());
        assertThat(Duration.between(joined, Instant.now())).isGreaterThanOrEqualTo(Duration.ofMillis(2900));
        awaitGuests(0);
    }

    @Test
    void manyGuestsAtOnceGetExactlyTheFreeSlots() throws Exception {
        CountDownLatch go = new CountDownLatch(1);
        List<CompletableFuture<TestClient>> joining = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            joining.add(CompletableFuture.supplyAsync(() -> {
                try {
                    TestClient client = connect();
                    go.await();
                    client.send(GUEST);
                    return client;
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }, Executors.newVirtualThreadPerTaskExecutor()));
        }
        while (clients.size() < 20) {
            Thread.sleep(10);
        }
        go.countDown();
        List<TestClient> crowd = new ArrayList<>();
        for (CompletableFuture<TestClient> future : joining) {
            crowd.add(future.get(WAIT.toSeconds(), TimeUnit.SECONDS));
        }

        int ready = 0;
        int turnedAway = 0;
        for (TestClient client : crowd) {
            String outcome = firstOutcome(client);
            if (READY.equals(outcome)) {
                ready++;
            } else {
                assertThat(outcome).isEqualTo("closed " + LiveUpdatesHandler.TOO_MANY_GUESTS.getCode());
                turnedAway++;
            }
        }

        assertThat(ready).isEqualTo(2);
        assertThat(turnedAway).isEqualTo(18);
        assertThat(handler.guestConnections()).isEqualTo(2);
    }

    @Test
    void aGuestWhoNeverSaysAnythingIsClosedLikeAnyoneElse() throws Exception {
        TestClient silent = connect();

        assertThat(silent.awaitClose().getCode()).isEqualTo(LiveUpdatesHandler.UNAUTHORIZED.getCode());
        assertThat(handler.guestConnections()).isZero();
    }

    private static String firstOutcome(TestClient client) throws Exception {
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (System.nanoTime() < deadline) {
            String message = client.messages.peek();
            if (message != null) {
                return message;
            }
            if (client.closed.isDone()) {
                return "closed " + client.closed.get().getCode();
            }
            Thread.sleep(10);
        }
        throw new AssertionError("No message and no close within " + WAIT);
    }

    private TestClient guest() throws Exception {
        TestClient client = connect();
        client.send(GUEST);
        assertThat(client.next()).isEqualTo(READY);
        return client;
    }

    private TestClient connect() throws Exception {
        TestClient client = new TestClient();
        client.session = new StandardWebSocketClient()
                .execute(client, new WebSocketHttpHeaders(), URI.create("ws://localhost:" + port + LiveUpdatesConfig.PATH))
                .get(WAIT.toSeconds(), TimeUnit.SECONDS);
        clients.add(client);
        return client;
    }

    private void awaitGuests(int expected) throws InterruptedException {
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (handler.guestConnections() != expected && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertThat(handler.guestConnections()).isEqualTo(expected);
    }
}
