package io.github.susshruthpothula.pulsevigil.check;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@Component
public class CheckQueue {

    private static final Logger log = LoggerFactory.getLogger(CheckQueue.class);

    private final StringRedisTemplate redis;
    private final JsonMapper jsonMapper;
    private final String key;

    public CheckQueue(StringRedisTemplate redis, JsonMapper jsonMapper,
                      @Value("${pulsevigil.queue.key}") String key) {
        this.redis = redis;
        this.jsonMapper = jsonMapper;
        this.key = key;
    }

    public void pushAll(List<CheckJob> jobs) {
        if (jobs.isEmpty()) {
            return;
        }
        List<String> values = jobs.stream().map(jsonMapper::writeValueAsString).toList();
        redis.opsForList().leftPushAll(key, values);
    }

    /**
     * Waits up to {@code timeout} for the oldest job. Jobs are pushed on the left and taken from the right,
     * so they come out in the order they were queued.
     */
    public Optional<CheckJob> take(Duration timeout) {
        String value = redis.opsForList().rightPop(key, timeout);
        if (value == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(jsonMapper.readValue(value, CheckJob.class));
        } catch (JacksonException e) {
            log.warn("Dropping a job that could not be read: {}", value);
            return Optional.empty();
        }
    }
}
