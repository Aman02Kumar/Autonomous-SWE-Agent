package com.sweagent.service;

import java.util.Map;
import java.util.function.Consumer;

/**
 * Pub/sub for streaming run progress to WebSocket clients.
 *
 * <p>Two implementations: {@link InProcessEventBus} (default, single instance)
 * and {@link RedisEventBus} (cross-instance). {@link #backend()} reports which
 * one is live so the limitation is never invisible.
 */
public interface EventBus {

    record RunEvent(String event, String runId, Map<String, Object> data) {
    }

    /** "in-process" or "redis". */
    String backend();

    void subscribe(String runId, Consumer<RunEvent> listener);

    void unsubscribe(String runId, Consumer<RunEvent> listener);

    void publish(String runId, String eventType, Map<String, Object> data);
}
