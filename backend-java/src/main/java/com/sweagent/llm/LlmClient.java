package com.sweagent.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sweagent.config.AgentProperties;
import com.sweagent.domain.Enums.LlmMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Gemini client with an explicit, observable live/mock boundary.
 *
 * <p>{@link #mode()} reports whether a real model is reachable. Every mocked call
 * is logged at WARN and counted, so the API and UI can state plainly that no
 * inference took place -- the single most important honesty property of this
 * system.
 *
 * <p>Talks to the REST API directly rather than pulling in a vendor SDK: the
 * surface used here is one endpoint, and it keeps the dependency tree small.
 */
@Component
public class LlmClient {

    private static final Logger log = LoggerFactory.getLogger(LlmClient.class);

    private final AgentProperties properties;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;

    /** Upstream conditions that clear on their own if we wait and retry. */
    private static final java.util.List<String> TRANSIENT_MARKERS = java.util.List.of(
            "503", "unavailable", "high demand", "overloaded",
            "429", "rate limit", "resource_exhausted",
            "500", "internal error", "502", "504", "deadline", "timeout"
    );

    private final AtomicLong mockCallCount = new AtomicLong();
    private final AtomicLong liveCallCount = new AtomicLong();
    private final AtomicLong retryCount = new AtomicLong();

    public LlmClient(AgentProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.restClient = RestClient.builder()
                .baseUrl(properties.getLlm().getEndpoint())
                .build();

        if (mode() == LlmMode.MOCK) {
            log.warn("LLM_MODE=mock - no API key configured. All agent reasoning will return "
                    + "scripted placeholders, NOT real analysis.");
        } else {
            log.info("LLM_MODE=live, model={}", properties.getLlm().getModel());
        }
    }

    public LlmMode mode() {
        String key = properties.getLlm().getApiKey();
        return (key == null || key.isBlank()) ? LlmMode.MOCK : LlmMode.LIVE;
    }

    public long mockCallCount() {
        return mockCallCount.get();
    }

    public long liveCallCount() {
        return liveCallCount.get();
    }

    public long retryCount() {
        return retryCount.get();
    }

    /**
     * Generate a structured response conforming to {@code type}.
     *
     * <p>Falls back to a scripted fixture when no key is configured, or when the
     * live call fails -- a run must degrade visibly rather than crash.
     */
    /**
     * Generate structured output.
     *
     * @param demoWorkspace true only when operating on the bundled sample repo.
     *                      Gates the scripted walkthrough fixtures, which edit
     *                      specific files and must never reach a real project.
     */
    public <T> T generateStructured(String prompt, Class<T> type, String systemInstruction,
                                    boolean demoWorkspace) {
        if (mode() == LlmMode.LIVE) {
            int attempts = Math.max(1, properties.getLlm().getMaxAttempts());
            for (int attempt = 1; attempt <= attempts; attempt++) {
                try {
                    T result = callGemini(prompt, type, systemInstruction);
                    liveCallCount.incrementAndGet();
                    return result;
                } catch (Exception e) {
                    boolean lastAttempt = attempt == attempts;
                    if (lastAttempt || !isTransient(e)) {
                        log.error("Live Gemini generation for {} failed{}: {}",
                                type.getSimpleName(),
                                lastAttempt ? " after " + attempt + " attempts" : " (not retryable)",
                                e.getMessage());
                        break;
                    }
                    // Exponential backoff with jitter, so concurrent agents do not
                    // retry in lockstep and re-trigger the same overload.
                    double delay = Math.min(
                            properties.getLlm().getRetryBaseSeconds() * Math.pow(2, attempt - 1),
                            properties.getLlm().getRetryMaxSeconds());
                    delay *= 0.5 + Math.random();
                    retryCount.incrementAndGet();
                    log.warn("{} hit a transient error (attempt {}/{}): {}. Retrying in {}s.",
                            type.getSimpleName(), attempt, attempts,
                            abbreviate(e.getMessage()), String.format("%.1f", delay));
                    try {
                        Thread.sleep((long) (delay * 1000));
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }

        mockCallCount.incrementAndGet();
        if (mode() == LlmMode.LIVE) {
            // A key IS configured, so this is a degraded live run, not mock mode.
            // That distinction matters: the output is fabricated even though the
            // system is nominally live, which is the most misleading state possible.
            log.error("DEGRADED - falling back to a scripted {} fixture because the live "
                    + "model could not be reached. This output is NOT real reasoning.",
                    type.getSimpleName());
        } else {
            log.warn("LLM_MODE=mock - returning scripted {} fixture. This is NOT model output. "
                            + "Configure swe.llm.api-key to enable live inference.",
                    type.getSimpleName());
        }
        return MockFixtures.build(type, prompt, demoWorkspace);
    }

    /**
     * A 503 "high demand" or 429 rate limit means "try again shortly", not "this
     * request is impossible". A hard quota exhaustion will not clear on a retry.
     */
    static boolean isTransient(Exception error) {
        String text = (error.getClass().getSimpleName() + " " + error.getMessage())
                .toLowerCase(java.util.Locale.ROOT);
        if (text.contains("quota") && text.contains("exceeded")) {
            return false;
        }
        return TRANSIENT_MARKERS.stream().anyMatch(text::contains);
    }

    private static String abbreviate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= 160 ? text : text.substring(0, 160);
    }

    private <T> T callGemini(String prompt, Class<T> type, String systemInstruction) throws Exception {
        String schema = JsonSchemaGenerator.forType(type, objectMapper);
        String instruction = """
                %s
                You MUST respond ONLY with a single valid JSON object that strictly adheres to
                this JSON Schema:
                %s
                Do not include markdown code fences. Output raw, parseable JSON only.
                """.formatted(
                systemInstruction == null
                        ? "You are an autonomous software engineering AI." : systemInstruction,
                schema);

        ObjectNode request = objectMapper.createObjectNode();
        ObjectNode systemPart = request.putObject("systemInstruction");
        systemPart.putArray("parts").addObject().put("text", instruction);

        request.putArray("contents")
                .addObject()
                .put("role", "user")
                .putArray("parts")
                .addObject()
                .put("text", prompt);

        ObjectNode generationConfig = request.putObject("generationConfig");
        generationConfig.put("responseMimeType", "application/json");
        generationConfig.put("temperature", 0.2);

        String url = "/%s:generateContent?key=%s".formatted(
                properties.getLlm().getModel(), properties.getLlm().getApiKey());

        String body = restClient.post()
                .uri(url)
                .header("Content-Type", "application/json")
                .body(objectMapper.writeValueAsString(request))
                .retrieve()
                .body(String.class);

        JsonNode root = objectMapper.readTree(body);
        JsonNode textNode = root.path("candidates").path(0)
                .path("content").path("parts").path(0).path("text");
        if (textNode.isMissingNode()) {
            throw new IllegalStateException("Gemini response contained no text part: " + body);
        }

        return objectMapper.readValue(stripFences(textNode.asText()), type);
    }

    /** Models sometimes wrap JSON in markdown fences despite instructions. */
    static String stripFences(String raw) {
        String text = raw == null ? "" : raw.trim();
        if (text.startsWith("```")) {
            int firstNewline = text.indexOf('\n');
            if (firstNewline >= 0) {
                text = text.substring(firstNewline + 1);
            }
            int lastFence = text.lastIndexOf("```");
            if (lastFence >= 0) {
                text = text.substring(0, lastFence);
            }
        }
        return text.trim();
    }

    Duration timeout() {
        return Duration.ofSeconds(properties.getLlm().getTimeoutSeconds());
    }
}
