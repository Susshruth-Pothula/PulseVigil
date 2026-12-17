package io.github.susshruthpothula.pulsevigil.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

class LiveSessionTest {

    private static final TextMessage READY = new TextMessage("ready");
    private static final Instant LATER = Instant.parse("2026-12-06T13:00:00Z");

    private final WebSocketSession socket = mock(WebSocketSession.class);
    private final List<String> sent = new CopyOnWriteArrayList<>();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-06T12:00:00Z"));
    private final CountDownLatch release = new CountDownLatch(1);

    @BeforeEach
    void setUp() throws IOException {
        when(socket.getId()).thenReturn("s1");
        doAnswer(invocation -> {
            sent.add(invocation.<TextMessage>getArgument(0).getPayload());
            return null;
        }).when(socket).sendMessage(any());
    }

    @AfterEach
    void tearDown() {
        release.countDown();
    }

    @Test
    void sendsNothingBeforeLoginAndEverythingInOrderAfter() throws Exception {
        LiveSession live = new LiveSession(socket, 1000, Duration.ofSeconds(5), clock);

        live.sendIfAuthenticated(new TextMessage("too early"));
        live.authenticated(READY, LATER);
        for (int i = 0; i < 50; i++) {
            live.sendIfAuthenticated(new TextMessage("event " + i));
        }

        verify(socket, timeout(2000).times(51)).sendMessage(any());
        assertThat(sent).first().isEqualTo("ready");
        assertThat(sent).hasSize(51).doesNotContain("too early");
        for (int i = 0; i < 50; i++) {
            assertThat(sent.get(i + 1)).isEqualTo("event " + i);
        }
    }

    @Test
    void aTokenThatExpiredJustBeforeLoginGetsNoReady() throws Exception {
        LiveSession live = new LiveSession(socket, 1000, Duration.ofSeconds(5), clock);
        Instant expiresAt = clock.instant();

        live.authenticated(READY, expiresAt);
        live.sendIfAuthenticated(new TextMessage("event"));

        verify(socket, timeout(2000)).close(LiveUpdatesHandler.UNAUTHORIZED);
        verify(socket, never()).sendMessage(any());
        assertThat(live.isAuthenticated()).isFalse();
    }

    @Test
    void tooMuchWaitingClosesTheConnection() throws Exception {
        CountDownLatch sending = blockSends();
        LiveSession live = new LiveSession(socket, 100, Duration.ofSeconds(5), clock);
        live.authenticated(new TextMessage("x".repeat(40)), LATER);
        assertThat(sending.await(2, TimeUnit.SECONDS)).isTrue();

        live.sendIfAuthenticated(new TextMessage("y".repeat(40)));
        verify(socket, never()).close(any());
        live.sendIfAuthenticated(new TextMessage("z".repeat(40)));

        verify(socket, timeout(2000)).close(LiveSession.TOO_SLOW);
    }

    @Test
    void aSendThatTakesTooLongClosesTheConnection() throws Exception {
        CountDownLatch sending = blockSends();
        LiveSession live = new LiveSession(socket, 65536, Duration.ofSeconds(5), clock);
        live.authenticated(READY, LATER);
        assertThat(sending.await(2, TimeUnit.SECONDS)).isTrue();

        clock.advance(Duration.ofSeconds(5));
        live.sendIfAuthenticated(new TextMessage("still within the limit"));
        verify(socket, never()).close(any());

        clock.advance(Duration.ofSeconds(1));
        live.sendIfAuthenticated(new TextMessage("too late"));

        verify(socket, timeout(2000)).close(LiveSession.TOO_SLOW);
    }

    @Test
    void aBlockedClientDoesntBlockTheCaller() throws Exception {
        CountDownLatch sending = blockSends();
        LiveSession live = new LiveSession(socket, 65536, Duration.ofSeconds(5), clock);
        live.authenticated(READY, LATER);
        assertThat(sending.await(2, TimeUnit.SECONDS)).isTrue();

        long start = System.nanoTime();
        for (int i = 0; i < 100; i++) {
            live.sendIfAuthenticated(new TextMessage("event " + i));
        }

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(1));
    }

    @Test
    void aFailedSendClosesTheConnection() throws Exception {
        doThrow(new IOException("Broken pipe")).when(socket).sendMessage(any());
        LiveSession live = new LiveSession(socket, 65536, Duration.ofSeconds(5), clock);

        live.authenticated(READY, LATER);

        verify(socket, timeout(2000)).close(CloseStatus.SERVER_ERROR);
    }

    @Test
    void nothingIsSentOnceClosed() throws Exception {
        LiveSession live = new LiveSession(socket, 65536, Duration.ofSeconds(5), clock);
        live.authenticated(READY, LATER);
        verify(socket, timeout(2000)).sendMessage(any());

        live.closed();
        live.sendIfAuthenticated(new TextMessage("after"));
        live.authenticated(READY, LATER);

        Thread.sleep(200);
        assertThat(sent).containsExactly("ready");
        assertThat(live.isAuthenticated()).isFalse();
    }

    @Test
    void closingTwiceClosesOnce() throws Exception {
        LiveSession live = new LiveSession(socket, 65536, Duration.ofSeconds(5), clock);

        live.close(LiveUpdatesHandler.UNAUTHORIZED);
        live.close(LiveSession.TOO_SLOW);

        verify(socket, timeout(2000)).close(LiveUpdatesHandler.UNAUTHORIZED);
        Thread.sleep(200);
        verify(socket, never()).close(LiveSession.TOO_SLOW);
    }

    @Test
    void aGuestGetsReadyAndEvents() throws Exception {
        AtomicInteger released = new AtomicInteger();
        LiveSession live = new LiveSession(socket, 65536, Duration.ofSeconds(5), clock);

        assertThat(live.guest(READY, released::incrementAndGet)).isTrue();
        live.sendIfAuthenticated(new TextMessage("event"));

        verify(socket, timeout(2000).times(2)).sendMessage(any());
        assertThat(sent).containsExactly("ready", "event");
        assertThat(released).hasValue(0);
    }

    @Test
    void aGuestSlotIsGivenBackOnceWhenTheServerCloses() throws Exception {
        AtomicInteger released = new AtomicInteger();
        LiveSession live = new LiveSession(socket, 65536, Duration.ofSeconds(5), clock);
        live.guest(READY, released::incrementAndGet);

        live.close(LiveUpdatesHandler.GUEST_TIME_LIMIT);
        live.close(LiveSession.TOO_SLOW);
        live.closed();

        assertThat(released).hasValue(1);
        verify(socket, timeout(2000)).close(LiveUpdatesHandler.GUEST_TIME_LIMIT);
    }

    @Test
    void aGuestSlotIsGivenBackWhenTheClientLeaves() {
        AtomicInteger released = new AtomicInteger();
        LiveSession live = new LiveSession(socket, 65536, Duration.ofSeconds(5), clock);
        live.guest(READY, released::incrementAndGet);

        live.closed();
        live.closed();

        assertThat(released).hasValue(1);
    }

    @Test
    void aGuestSlotIsGivenBackWhenASendFails() throws Exception {
        doThrow(new IOException("Broken pipe")).when(socket).sendMessage(any());
        AtomicInteger released = new AtomicInteger();
        LiveSession live = new LiveSession(socket, 65536, Duration.ofSeconds(5), clock);

        live.guest(READY, released::incrementAndGet);

        verify(socket, timeout(2000)).close(CloseStatus.SERVER_ERROR);
        assertThat(released).hasValue(1);
    }

    @Test
    void aGuestSlotIsGivenBackWhenTheGuestIsTooSlow() throws Exception {
        CountDownLatch sending = blockSends();
        AtomicInteger released = new AtomicInteger();
        LiveSession live = new LiveSession(socket, 100, Duration.ofSeconds(5), clock);
        live.guest(new TextMessage("x".repeat(40)), released::incrementAndGet);
        assertThat(sending.await(2, TimeUnit.SECONDS)).isTrue();

        live.sendIfAuthenticated(new TextMessage("y".repeat(40)));
        live.sendIfAuthenticated(new TextMessage("z".repeat(40)));

        verify(socket, timeout(2000)).close(LiveSession.TOO_SLOW);
        assertThat(released).hasValue(1);
    }

    @Test
    void aClosedConnectionCantBecomeAGuest() throws Exception {
        AtomicInteger released = new AtomicInteger();
        LiveSession live = new LiveSession(socket, 65536, Duration.ofSeconds(5), clock);
        live.closed();

        assertThat(live.guest(READY, released::incrementAndGet)).isFalse();

        live.close(LiveSession.TOO_SLOW);
        Thread.sleep(200);
        assertThat(released).hasValue(0);
        assertThat(live.isAuthenticated()).isFalse();
        verify(socket, never()).sendMessage(any());
    }

    private CountDownLatch blockSends() throws IOException {
        CountDownLatch sending = new CountDownLatch(1);
        doAnswer(invocation -> {
            sending.countDown();
            release.await();
            return null;
        }).when(socket).sendMessage(any());
        return sending;
    }

    static final class MutableClock extends Clock {

        private final AtomicReference<Instant> now;

        MutableClock(Instant start) {
            this.now = new AtomicReference<>(start);
        }

        void advance(Duration duration) {
            now.updateAndGet(instant -> instant.plus(duration));
        }

        @Override
        public Instant instant() {
            return now.get();
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
