package io.github.susshruthpothula.pulsevigil.check;

import io.github.susshruthpothula.pulsevigil.metrics.PulsevigilMetrics;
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
    private final String keyPrefix;
    private final PulsevigilMetrics metrics;

    public CheckQueue(StringRedisTemplate redis, JsonMapper jsonMapper,
                      @Value("${pulsevigil.queue.key}") String keyPrefix, PulsevigilMetrics metrics) {
        this.redis = redis;
        this.jsonMapper = jsonMapper;
        this.keyPrefix = keyPrefix;
        this.metrics = metrics;
    }

    public long length(String region) {
        Long size = redis.opsForList().size(keyFor(region));
        return size == null ? 0 : size;
    }

    /** Each region has its own list, so a check queued for one region is only run by that region's agents. */
    public String keyFor(String region) {
        return keyPrefix + ":" + region;
    }

    public void pushAll(String region, List<CheckJob> jobs) {
        if (jobs.isEmpty()) {
            return;
        }
        List<String> values = jobs.stream().map(jsonMapper::writeValueAsString).toList();
        redis.opsForList().leftPushAll(keyFor(region), values);
    }

    /**
     * Waits up to {@code timeout} for the oldest job in this region's list. Jobs are pushed on the left and taken from the right,
     * so they come out in the order they were queued.
     */
    public Optional<CheckJob> take(String region, Duration timeout) {
        String value = redis.opsForList().rightPop(keyFor(region), timeout);
        if (value == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(jsonMapper.readValue(value, CheckJob.class));
        } catch (JacksonException e) {
            log.warn("Dropping a job that could not be read: {}", value);
            metrics.checkDropped(region, PulsevigilMetrics.DropReason.UNREADABLE);
            return Optional.empty();
        }
    }
}
