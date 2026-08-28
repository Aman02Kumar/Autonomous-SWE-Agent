package com.sweagent.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * In-memory pub/sub. Correct and fastest for a single instance.
 *
 * <p>Events do not cross process boundaries: with two instances, a browser
 * connected to instance A sees no updates for a run executing on instance B.
 * Enable {@link RedisEventBus} when running more than one.
 */
public class InProcessEventBus implements EventBus {

    private static final Logger log = LoggerFactory.getLogger(InProcessEventBus.class);

    private final Map<String, List<Consumer<RunEvent>>> subscribers = new ConcurrentHashMap<>();

    @Override
    public String backend() {
        return "in-process";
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
        for (Consumer<RunEvent> listener : subscribers.getOrDefault(runId, List.of())) {
            try {
                listener.accept(event);
            } catch (Exception e) {
                // One broken client must never interrupt the run producing events.
                log.warn("Subscriber for run {} threw while handling {}: {}",
                        runId, eventType, e.getMessage());
            }
        }
    }
}
