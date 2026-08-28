package com.sweagent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.PatternTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Redis-backed pub/sub, so live updates work across multiple instances.
 *
 * <p>Every event is published to {@code swe:run:{runId}} and delivered back to
 * local subscribers through the pattern listener — including events this
 * instance published, so behaviour is identical whether the run executes here
 * or on another node.
 */
public class RedisEventBus implements EventBus, MessageListener {

    private static final Logger log = LoggerFactory.getLogger(RedisEventBus.class);
    private static final String CHANNEL_PREFIX = "swe:run:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final Map<String, List<Consumer<RunEvent>>> subscribers = new ConcurrentHashMap<>();

    public RedisEventBus(StringRedisTemplate redisTemplate,
                         RedisMessageListenerContainer listenerContainer,
                         ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        listenerContainer.addMessageListener(this, new PatternTopic(CHANNEL_PREFIX + "*"));
        log.info("Event bus backend: redis");
    }

    @Override
    public String backend() {
        return "redis";
    }

    @Override
    public void subscribe(String runId, Consumer<RunEvent> listener) {
        subscribers.computeIfAbsent(runId, key -> new CopyOnWriteArrayList<>()).add(listener);
    }

    @Override
    public void unsubscribe(String runId, Consumer<RunEvent> listener) {
        List<Consumer<RunEvent>> listeners = subscribers.get(runId);
        if (listeners != null) {
            listeners.remove(listener);
            if (listeners.isEmpty()) {
                subscribers.remove(runId);
            }
        }
    }

    @Override
    public void publish(String runId, String eventType, Map<String, Object> data) {
        RunEvent event = new RunEvent(eventType, runId, data == null ? Map.of() : data);
        try {
            redisTemplate.convertAndSend(CHANNEL_PREFIX + runId,
                    objectMapper.writeValueAsString(event));
        } catch (Exception e) {
            // Redis being briefly unreachable must not fail the agent run, but a
            // dropped event means a client misses an update -- so say so.
            log.error("Could not publish {} for run {} to Redis: {}. "
                    + "Delivering to local subscribers only.", eventType, runId, e.getMessage());
            deliverLocally(event);
        }
    }

    /** Called by Redis for every event, including ones this instance published. */
    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            RunEvent event = objectMapper.readValue(
                    new String(message.getBody(), StandardCharsets.UTF_8), RunEvent.class);
            deliverLocally(event);
        } catch (Exception e) {
            log.warn("Could not decode a Redis event: {}", e.getMessage());
        }
    }

    private void deliverLocally(RunEvent event) {
        for (Consumer<RunEvent> listener : subscribers.getOrDefault(event.runId(), List.of())) {
            try {
                listener.accept(event);
            } catch (Exception e) {
                log.warn("Subscriber for run {} threw: {}", event.runId(), e.getMessage());
            }
        }
    }
}
