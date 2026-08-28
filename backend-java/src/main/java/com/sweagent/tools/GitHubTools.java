package com.sweagent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sweagent.config.AgentProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * GitHub REST client.
 *
 * <p>Without a token, every method returns a payload flagged {@code simulated:true}
 * so the stack stays demoable offline. Callers must read that flag as "no API
 * call happened", never as "this succeeded".
 */
@Component
public class GitHubTools {

    private static final Logger log = LoggerFactory.getLogger(GitHubTools.class);

    private final AgentProperties properties;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;

    public GitHubTools(AgentProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.restClient = RestClient.builder()
                .baseUrl(properties.getGithub().getApiBase())
                .defaultHeader("Accept", "application/vnd.github+json")
                .defaultHeader("X-GitHub-Api-Version", "2022-11-28")
                .defaultHeader("User-Agent", "Autonomous-SWE-Agent")
                .build();
    }

    public boolean isLive() {
        String token = properties.getGithub().getToken();
        return token != null && !token.isBlank();
    }

    /**
     * Resolve which credential to act with.
     *
     * <p>A caller-supplied token (the signed-in user's own) always wins over the
     * server-wide one, so a run pushes to repositories that person authorised
     * rather than everything the operator can reach.
     */
    private String resolveToken(String callerToken) {
        if (callerToken != null && !callerToken.isBlank()) {
            return callerToken;
        }
        String configured = properties.getGithub().getToken();
        return (configured == null || configured.isBlank()) ? null : configured;
    }

    private RestClient.RequestHeadersSpec<?> authorised(RestClient.RequestHeadersSpec<?> spec) {
        return isLive() ? spec.header("Authorization", "Bearer " + properties.getGithub().getToken()) : spec;
    }

    public Map<String, Object> getRepo(String owner, String repo) {
        if (!isLive()) {
            return new LinkedHashMap<>(Map.of(
                    "name", repo,
                    "full_name", owner + "/" + repo,
                    "clone_url", "https://github.com/" + owner + "/" + repo + ".git",
                    "html_url", "https://github.com/" + owner + "/" + repo,
                    "default_branch", "main",
                    "simulated", true));
        }
        JsonNode node = authorised(restClient.get().uri("/repos/{owner}/{repo}", owner, repo))
                .retrieve().body(JsonNode.class);
        return objectMapper.convertValue(node, Map.class);
    }

    public List<Map<String, Object>> listIssues(String owner, String repo) {
        if (!isLive()) {
            log.warn("GITHUB_MODE=simulated - returning fixture issues, no API call made.");
            return List.of(
                    new LinkedHashMap<>(Map.of(
                            "number", 1,
                            "title", "Fix expired JWT tokens accepted by authentication middleware",
                            "body", "Expired JWT tokens are currently accepted. verify_token() does "
                                    + "not check the exp claim.",
                            "simulated", true)),
                    new LinkedHashMap<>(Map.of(
                            "number", 2,
                            "title", "Add test coverage for token signature tampering",
                            "body", "Ensure tests catch tampered payloads with invalid HMAC signatures.",
                            "simulated", true)));
        }

        JsonNode issues = authorised(restClient.get()
                .uri("/repos/{owner}/{repo}/issues?state=open", owner, repo))
                .retrieve().body(JsonNode.class);

        List<Map<String, Object>> result = new ArrayList<>();
        if (issues != null && issues.isArray()) {
            for (JsonNode issue : issues) {
                // The issues endpoint also returns pull requests; drop them.
                if (!issue.has("pull_request")) {
                    result.add(objectMapper.convertValue(issue, Map.class));
                }
            }
        }
        return result;
    }

    public record PullRequestResult(String htmlUrl, int number, boolean simulated) {
    }

    public PullRequestResult createDraftPullRequest(String owner, String repo, String title,
                                                    String body, String head, String base) {
        return createDraftPullRequest(owner, repo, title, body, head, base, null);
    }

    /**
     * Open a draft pull request.
     *
     * @param callerToken the signed-in user's GitHub token, or null to fall back
     *                    to the server-wide one
     */
    public PullRequestResult createDraftPullRequest(String owner, String repo, String title,
                                                    String body, String head, String base,
                                                    String callerToken) {
        String token = resolveToken(callerToken);
        if (token == null) {
            log.warn("GITHUB_MODE=simulated - no pull request was created. Sign in with GitHub, "
                    + "or configure swe.github.token, to open real pull requests.");
            return new PullRequestResult(
                    "https://github.com/" + owner + "/" + repo + "/pulls?simulated=1", 0, true);
        }

        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("title", title);
        payload.put("body", body);
        payload.put("head", head);
        payload.put("base", base);
        payload.put("draft", true);

        JsonNode response = restClient.post()
                .uri("/repos/{owner}/{repo}/pulls", owner, repo)
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .body(payload)
                .retrieve()
                .onStatus(HttpStatusCode::isError, (request, res) -> {
                    // GitHub's message here is actionable; surface it rather than a bare status.
                    String detail = new String(res.getBody().readAllBytes());
                    throw new IllegalStateException(
                            "GitHub API " + res.getStatusCode().value() + ": "
                                    + detail.substring(0, Math.min(400, detail.length())));
                })
                .body(JsonNode.class);

        if (response == null) {
            throw new IllegalStateException("GitHub returned an empty pull request response");
        }
        return new PullRequestResult(
                response.path("html_url").asText(),
                response.path("number").asInt(),
                false);
    }
}
