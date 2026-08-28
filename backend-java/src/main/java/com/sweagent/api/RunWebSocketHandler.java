package com.sweagent.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sweagent.service.EventBus;
import com.sweagent.service.EventBus.RunEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Streams a run's progress over {@code /ws/runs/{runId}}.
 *
 * <p>Mirrors the Python backend's endpoint, including the {@code ping}/{@code pong}
 * heartbeat the frontend's reconnect logic relies on.
 */
@Component
public class RunWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(RunWebSocketHandler.class);

    private final EventBus eventBus;
    private final ObjectMapper objectMapper;

    private final Map<String, Consumer<RunEvent>> listeners = new ConcurrentHashMap<>();
    private final Map<String, String> sessionRuns = new ConcurrentHashMap<>();

    public RunWebSocketHandler(EventBus eventBus, ObjectMapper objectMapper) {
        this.eventBus = eventBus;
        this.objectMapper = objectMapper;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        String runId = extractRunId(session);
        if (runId == null) {
            closeQuietly(session, CloseStatus.BAD_DATA);
            return;
        }

        sessionRuns.put(session.getId(), runId);
        Consumer<RunEvent> listener = event -> send(session, event);
        listeners.put(session.getId(), listener);
        eventBus.subscribe(runId, listener);

        log.info("WebSocket client connected for run {}", runId);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        if ("ping".equals(message.getPayload())) {
            try {
                session.sendMessage(new TextMessage("{\"event\":\"pong\"}"));
            } catch (IOException e) {
                log.debug("Could not answer ping: {}", e.getMessage());
            }
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        String runId = sessionRuns.remove(session.getId());
        Consumer<RunEvent> listener = listeners.remove(session.getId());
        if (runId != null && listener != null) {
            eventBus.unsubscribe(runId, listener);
        }
        log.info("WebSocket client disconnected for run {}", runId);
    }

    private void send(WebSocketSession session, RunEvent event) {
        if (!session.isOpen()) {
            return;
        }
        try {
            // Sessions are not thread-safe: the event bus can publish from any
            // agent thread, so serialise writes per session.
            synchronized (session) {
                session.sendMessage(new TextMessage(objectMapper.writeValueAsString(event)));
            }
        } catch (Exception e) {
            log.debug("Could not push event to client: {}", e.getMessage());
        }
    }

    private static String extractRunId(WebSocketSession session) {
        if (session.getUri() == null) {
            return null;
        }
        String path = session.getUri().getPath();
        int index = path.lastIndexOf('/');
        return (index < 0 || index == path.length() - 1) ? null : path.substring(index + 1);
    }

    private static void closeQuietly(WebSocketSession session, CloseStatus status) {
        try {
            session.close(status);
        } catch (IOException ignored) {
            // Already gone.
        }
    }
}
