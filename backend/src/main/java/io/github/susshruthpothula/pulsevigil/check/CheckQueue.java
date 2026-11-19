package io.github.susshruthpothula.pulsevigil.check;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
public class CheckQueue {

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
}
