package io.github.susshruthpothula.pulsevigil.status;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.susshruthpothula.pulsevigil.status.PublicStatus.Overall;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class PublicStatusServiceTest {

    private static final Duration TTL = Duration.ofSeconds(30);

    private final PublicStatusBuilder builder = mock(PublicStatusBuilder.class);
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-07T12:00:00Z"));
    private final PublicStatusService service = new PublicStatusService(builder, TTL, clock);

    private static PublicStatus status(String title) {
        return new PublicStatus(title, Overall.NONE, Instant.EPOCH, List.of(), List.of(), List.of());
    }

    @Test
    void buildsOnceAndReusesItUntilItExpires() {
        when(builder.build(any())).thenReturn(status("first"), status("second"));

        assertThat(service.current().title()).isEqualTo("first");
        clock.advance(TTL.minusMillis(1));
        assertThat(service.current().title()).isEqualTo("first");
        verify(builder, times(1)).build(any());

        clock.advance(Duration.ofMillis(1));
        assertThat(service.current().title()).isEqualTo("second");
        verify(builder, times(2)).build(any());
    }

    @Test
    void manyRequestsAfterExpiryBuildItOnlyOnce() throws Exception {
        when(builder.build(any())).thenReturn(status("old"));
        service.current();
        clock.advance(TTL);

        int callers = 20;
        CountDownLatch allWaiting = new CountDownLatch(callers);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger builds = new AtomicInteger();
        when(builder.build(any())).thenAnswer(invocation -> {
            builds.incrementAndGet();
            release.await(5, TimeUnit.SECONDS);
            return status("new");
        });

        ExecutorService pool = Executors.newFixedThreadPool(callers);
        try {
            List<Future<PublicStatus>> answers = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                answers.add(pool.submit(() -> {
                    allWaiting.countDown();
                    return service.current();
                }));
            }
            assertThat(allWaiting.await(5, TimeUnit.SECONDS)).isTrue();
            Thread.sleep(200);
            release.countDown();
            for (Future<PublicStatus> answer : answers) {
                assertThat(answer.get(5, TimeUnit.SECONDS).title()).isEqualTo("new");
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(builds.get()).isEqualTo(1);
    }

    @Test
    void aFailedBuildIsntCachedAndTheNextRequestTriesAgain() {
        when(builder.build(any())).thenThrow(new IllegalStateException("database down")).thenReturn(status("ok"));

        assertThatThrownBy(service::current).isInstanceOf(IllegalStateException.class);

        assertThat(service.current().title()).isEqualTo("ok");
        verify(builder, times(2)).build(any());
    }

    @Test
    void theBuildGetsTheCurrentTime() {
        AtomicReference<Instant> asked = new AtomicReference<>();
        when(builder.build(any())).thenAnswer(invocation -> {
            asked.set(invocation.getArgument(0));
            return status("x");
        });

        service.current();

        assertThat(asked.get()).isEqualTo(clock.instant());
    }

    @Test
    void aNegativeCacheTimeIsRefused() {
        assertThatThrownBy(() -> new PublicStatusService(builder, Duration.ofSeconds(-1), clock))
                .isInstanceOf(IllegalStateException.class);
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
