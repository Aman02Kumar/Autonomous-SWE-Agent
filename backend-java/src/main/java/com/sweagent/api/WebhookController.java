package com.sweagent.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sweagent.config.AgentProperties;
import com.sweagent.domain.Enums.AgentMode;
import com.sweagent.service.RunService;
import com.sweagent.service.RunService.RunOwner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;

@RestController
@RequestMapping("/api/webhooks")
public class WebhookController {

    private static final Logger log = LoggerFactory.getLogger(WebhookController.class);
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final AgentProperties properties;
    private final ObjectMapper objectMapper;
    private final RunService runService;

    public WebhookController(AgentProperties properties, ObjectMapper objectMapper,
                             RunService runService) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.runService = runService;
    }

    @PostMapping("/github")
    public Map<String, Object> github(
            @RequestBody(required = false) byte[] body,
            @RequestHeader(value = "X-Hub-Signature-256", required = false) String signature,
            @RequestHeader(value = "X-GitHub-Event", defaultValue = "ping") String eventType) {

        byte[] payload = body == null ? new byte[0] : body;
        verifySignature(payload, signature);

        JsonNode node = null;
        String action = null;
        if (payload.length > 0) {
            try {
                node = objectMapper.readTree(payload);
                action = node.path("action").isMissingNode() ? null : node.path("action").asText();
            } catch (Exception e) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Malformed JSON payload");
            }
        }

        log.info("Received GitHub webhook: event={} action={}", eventType, action);

        Map<String, Object> response = new java.util.LinkedHashMap<>();
        response.put("status", "received");
        response.put("event", eventType);
        response.put("action", action);

        String triggered = maybeStartRun(eventType, action, node);
        response.put("run_id", triggered);
        response.put("triggered", triggered != null);
        return response;
    }

    /**
     * Start a run when a matching issue is opened or labelled.
     *
     * <p>Off unless {@code swe.github.auto-run-on-issue} is enabled, and gated on
     * a label by default. Reacting to every new issue would let anyone who can
     * file one spend this server's model quota, and would push branches nobody
     * asked for.
     *
     * @return the new run id, or null when nothing was started
     */
    private String maybeStartRun(String eventType, String action, JsonNode payload) {
        if (payload == null || !"issues".equals(eventType)) {
            return null;
        }
        if (!properties.getGithub().isAutoRunOnIssue()) {
            log.debug("Auto-run is disabled; ignoring {} {}", eventType, action);
            return null;
        }
        if (!"opened".equals(action) && !"labeled".equals(action) && !"reopened".equals(action)) {
            return null;
        }

        JsonNode issue = payload.path("issue");
        JsonNode repository = payload.path("repository");
        if (issue.isMissingNode() || repository.isMissingNode()) {
            return null;
        }

        String requiredLabel = properties.getGithub().getAutoRunLabel();
        if (requiredLabel != null && !requiredLabel.isBlank() && !hasLabel(issue, requiredLabel)) {
            log.info("Issue #{} has no '{}' label; not starting a run.",
                    issue.path("number").asInt(), requiredLabel);
            return null;
        }

        String fullName = repository.path("full_name").asText(null);
        String title = issue.path("title").asText("");
        if (fullName == null || title.isBlank()) {
            return null;
        }

        try {
            var run = runService.createRun(
                    fullName,
                    title,
                    issue.path("body").asText(""),
                    issue.path("number").asInt(),
                    AgentMode.ISSUE_RESOLUTION,
                    null,
                    repository.path("clone_url").asText(null),
                    repository.path("default_branch").asText("main"),
                    // No user is signed in for a webhook, so it acts with the
                    // server-wide token. That is exactly why auto-run is opt-in.
                    RunOwner.anonymous());

            runService.executeAsync(run.getId());
            log.info("Webhook started run {} for issue #{} in {}",
                    run.getId(), issue.path("number").asInt(), fullName);
            return run.getId();
        } catch (Exception e) {
            // A failed run must not make GitHub retry the delivery forever.
            log.error("Could not start a run for issue in {}: {}", fullName, e.getMessage());
            return null;
        }
    }

    private static boolean hasLabel(JsonNode issue, String wanted) {
        for (JsonNode label : issue.path("labels")) {
            if (wanted.equalsIgnoreCase(label.path("name").asText())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Validate GitHub's HMAC SHA-256 signature.
     *
     * <p>When a secret is configured the header is mandatory: treating a missing
     * signature as "nothing to check" would let any unauthenticated caller post
     * arbitrary payloads.
     */
    private void verifySignature(byte[] body, String signature) {
        String secret = properties.getGithub().getWebhookSecret();
        if (secret == null || secret.isBlank()) {
            log.warn("No webhook secret configured - accepting an unverified delivery. "
                    + "Set swe.github.webhook-secret before exposing this endpoint.");
            return;
        }
        if (signature == null || signature.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                    "Missing X-Hub-Signature-256 header");
        }

        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            String expected = "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));

            // Constant-time comparison: a fast-exit compare leaks the signature.
            if (!MessageDigest.isEqual(
                    expected.getBytes(StandardCharsets.UTF_8),
                    signature.getBytes(StandardCharsets.UTF_8))) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid signature");
            }
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "Could not verify signature: " + e.getMessage());
        }
    }
}
