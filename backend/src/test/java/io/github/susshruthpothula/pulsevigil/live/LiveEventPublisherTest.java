package io.github.susshruthpothula.pulsevigil.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import io.github.susshruthpothula.pulsevigil.check.CheckStatus;
import io.github.susshruthpothula.pulsevigil.live.LiveEvent.IncidentChange;
import io.github.susshruthpothula.pulsevigil.live.LiveEvent.MonitorChange;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.json.JsonMapper;

class LiveEventPublisherTest {

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final LiveEventPublisher publisher = new LiveEventPublisher(redis, JsonMapper.builder().build(), "events");

    @Test
    void eventsAreSentAsSmallJson() {
        publisher.publish(new LiveEvent.CheckResult(7, "eu-central", CheckStatus.DOWN, 120,
                Instant.parse("2026-12-06T12:00:00.123456Z")));
        publisher.publish(new LiveEvent.IncidentChanged(3, 7, IncidentChange.REOPENED));
        publisher.publish(new LiveEvent.MonitorChanged(7, MonitorChange.DELETED));

        verify(redis, timeout(2000)).convertAndSend("events", "{\"type\":\"check.result\",\"monitorId\":7,"
                + "\"region\":\"eu-central\",\"status\":\"DOWN\",\"responseTimeMs\":120,"
                + "\"checkedAt\":\"2026-12-06T12:00:00.123456Z\"}");
        verify(redis, timeout(2000)).convertAndSend("events",
                "{\"type\":\"incident.changed\",\"incidentId\":3,\"monitorId\":7,\"change\":\"REOPENED\"}");
        verify(redis, timeout(2000)).convertAndSend("events",
                "{\"type\":\"monitor.changed\",\"monitorId\":7,\"change\":\"DELETED\"}");
    }

    // a check or an incident never waits for Redis, and a Redis error never reaches them
    @Test
    void aSlowOrBrokenRedisDoesntReachTheCaller() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
            release.await();
            throw new RedisConnectionFailureException("Redis is down");
        }).when(redis).convertAndSend(eq("events"), anyString());

        long start = System.nanoTime();
        for (int i = 0; i < LiveEventPublisher.QUEUE_SIZE + 50; i++) {
            publisher.publish(new LiveEvent.MonitorChanged(i, MonitorChange.UPDATED));
        }
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(1));
        // one is being sent, QUEUE_SIZE wait, the rest are counted as dropped
        assertThat(publisher.droppedEvents()).isEqualTo(49);

        // the failures stay on the sending thread, the next event is still tried
        release.countDown();
        verify(redis, timeout(2000).atLeast(2)).convertAndSend(eq("events"), anyString());
        publisher.destroy();
    }
}
