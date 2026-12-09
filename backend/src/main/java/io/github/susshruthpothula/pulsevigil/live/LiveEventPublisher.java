package io.github.susshruthpothula.pulsevigil.live;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.json.JsonMapper;

@Component
public class LiveEventPublisher implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(LiveEventPublisher.class);

    static final int QUEUE_SIZE = 1000;

    private final StringRedisTemplate redis;
    private final JsonMapper jsonMapper;
    private final String channel;
    private final ThreadPoolExecutor sender;
    private final AtomicLong droppedEvents = new AtomicLong();

    public LiveEventPublisher(StringRedisTemplate redis, JsonMapper jsonMapper,
                              @Value("${pulsevigil.live.channel}") String channel) {
        this.redis = redis;
        this.jsonMapper = jsonMapper;
        this.channel = channel;
        this.sender = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(QUEUE_SIZE),
                Thread.ofPlatform().name("live-events").daemon().factory(),
                new ThreadPoolExecutor.AbortPolicy());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void publish(LiveEvent event) {
        String json;
        try {
            json = jsonMapper.writeValueAsString(event);
        } catch (RuntimeException e) {
            log.warn("Could not write live event {}: {}", event, e.getMessage());
            return;
        }
        try {
            sender.execute(() -> send(json));
        } catch (RejectedExecutionException e) {
            dropped(event);
        }
    }

    private void dropped(LiveEvent event) {
        if (sender.isShutdown()) {
            return;
        }
        long total = droppedEvents.incrementAndGet();
        if (total == 1 || total % 100 == 0) {
            log.warn("Dropped live event {} because {} are already waiting to be sent ({} dropped so far)",
                    event, QUEUE_SIZE, total);
        }
    }

    public long droppedEvents() {
        return droppedEvents.get();
    }

    private void send(String json) {
        try {
            redis.convertAndSend(channel, json);
        } catch (RuntimeException e) {
            log.warn("Could not publish a live event to Redis: {}", e.getMessage());
        }
    }

    @Override
    public void destroy() throws InterruptedException {
        sender.shutdown();
        sender.awaitTermination(2, TimeUnit.SECONDS);
    }
}
