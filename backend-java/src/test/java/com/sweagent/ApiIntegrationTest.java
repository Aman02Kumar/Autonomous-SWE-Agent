package com.sweagent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sweagent.persistence.AgentRunEntity;
import com.sweagent.service.RunService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ApiIntegrationTest {

    private static final String WEBHOOK_SECRET = "topsecret";

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) throws Exception {
        // Isolate the database and workspaces so tests never touch developer state.
        Path temp = Files.createTempDirectory("swe-agent-it");
        registry.add("spring.datasource.url",
                () -> "jdbc:h2:mem:it_" + UUID.randomUUID().toString().replace("-", "")
                        + ";DB_CLOSE_DELAY=-1");
        registry.add("swe.workspace-root", () -> temp.resolve("workspaces").toString());
        registry.add("swe.github.webhook-secret", () -> WEBHOOK_SECRET);
    }

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private RunService runService;

    @Autowired
    private ObjectMapper objectMapper;

    /**
     * Use Apache HttpClient rather than HttpURLConnection, which streams request
     * bodies and then cannot read a 401 response, throwing HttpRetryException
     * instead of surfacing the status the server correctly returned.
     */
    @BeforeEach
    void useHttpClientThatCanReadErrorResponses() {
        rest.getRestTemplate().setRequestFactory(new HttpComponentsClientHttpRequestFactory());
    }

    @Test
    @DisplayName("the root endpoint states which mode every subsystem is in")
    void rootReportsOperatingModes() {
        ResponseEntity<JsonNode> response = rest.getForEntity("/", JsonNode.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.get("llm_mode").asText()).isIn("live", "mock");
        assertThat(body.get("github_mode").asText()).isIn("live", "simulated");
        assertThat(body.get("implementation").asText()).isEqualTo("java-spring-boot");
    }

    @Test
    void settingsExposeFallbackWarnings() {
        ResponseEntity<JsonNode> response = rest.getForEntity("/api/settings", JsonNode.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.get("warnings").isArray()).isTrue();
        assertThat(body.get("warnings")).isNotEmpty();
        assertThat(body.get("effective_sandbox_mode").asText()).isIn("local", "docker");
    }

    @Test
    void listsRepositoriesWithSimulatedPlaceholders() {
        ResponseEntity<JsonNode> response = rest.getForEntity("/api/repos", JsonNode.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.isArray()).isTrue();
        // Nothing connected yet, so the placeholder must be flagged as simulated.
        assertThat(body.get(0).get("simulated").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("a run persists repo_name and executes through to the human gate")
    void runLifecycleReachesApprovalGate() {
        ResponseEntity<JsonNode> created = rest.postForEntity("/api/runs", Map.of(
                "repo_name", "demo-org/demo-project",
                "issue_title", "Fix expired JWT tokens accepted by authentication middleware",
                "issue_body", "verify_token does not check the exp claim."
        ), JsonNode.class);

        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode body = created.getBody();
        assertThat(body).isNotNull();

        String runId = body.get("id").asText();
        assertThat(body.get("repo_name").asText()).isEqualTo("demo-org/demo-project");
        assertThat(body.get("working_branch").asText()).startsWith("fix/swe-");

        // Run the graph synchronously so the assertions do not race the executor.
        runService.execute(runId);

        ResponseEntity<JsonNode> detail = rest.getForEntity("/api/runs/" + runId, JsonNode.class);
        assertThat(detail.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode run = detail.getBody();
        assertThat(run).isNotNull();
        assertThat(run.get("status").asText()).isEqualTo("awaiting_approval");
        assertThat(run.get("plan_json").isNull()).isFalse();
        assertThat(run.get("analysis_json").isNull()).isFalse();
        assertThat(run.get("test_results_json").isArray()).isTrue();
    }

    @Test
    @DisplayName("approving without a token reports a simulated PR, not a fabricated one")
    void approvalWithoutTokenIsHonest() {
        AgentRunEntity run = runService.createRun("demo-org/demo-project",
                "Fix expired JWT tokens accepted by authentication middleware",
                "verify_token does not check the exp claim.", 1,
                com.sweagent.domain.Enums.AgentMode.ISSUE_RESOLUTION, null, null, "main");
        runService.execute(run.getId());

        ResponseEntity<JsonNode> approval =
                rest.postForEntity("/api/runs/" + run.getId() + "/approve", null, JsonNode.class);

        assertThat(approval.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = approval.getBody();
        assertThat(body).isNotNull();
        assertThat(body.get("pr_number").asInt()).isZero();
        assertThat(body.get("pr_url").asText()).contains("simulated");
    }

    @Test
    @DisplayName("without OAuth configured, /me returns a labelled dev stub - not a fake sign-in")
    void authFallsBackToLabelledDevStub() {
        ResponseEntity<JsonNode> status = rest.getForEntity("/api/auth/status", JsonNode.class);
        assertThat(status.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(status.getBody()).isNotNull();
        assertThat(status.getBody().get("oauth_configured").asBoolean()).isFalse();
        assertThat(status.getBody().get("mode").asText()).isEqualTo("dev-stub");

        ResponseEntity<JsonNode> me = rest.getForEntity("/api/auth/me", JsonNode.class);
        assertThat(me.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(me.getBody()).isNotNull();
        assertThat(me.getBody().get("mode").asText()).isEqualTo("dev-stub");
        assertThat(me.getBody().get("username").asText()).isEqualTo("local-developer");
    }

    @Test
    void loginIsUnavailableUntilOauthIsConfigured() {
        ResponseEntity<String> response =
                rest.getForEntity("/api/auth/github/login", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void settingsReportRetrievalAndAuthBackends() {
        ResponseEntity<JsonNode> response = rest.getForEntity("/api/settings", JsonNode.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.get("retrieval_backend").asText()).isIn("gemini", "lexical");
        assertThat(body.get("auth_mode").asText()).isIn("oauth", "dev-stub");
        assertThat(body.get("event_bus_backend").asText()).isIn("in-process", "redis");
    }

    @Test
    void unknownRunReturns404() {
        assertThat(rest.getForEntity("/api/runs/run_missing", JsonNode.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(rest.postForEntity("/api/runs/run_missing/approve", null, JsonNode.class)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    // --------------------------------------------------------------- webhooks

    @Test
    @DisplayName("an unsigned webhook is rejected when a secret is configured")
    void webhookRejectsMissingSignature() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        ResponseEntity<String> response = rest.exchange("/api/webhooks/github", HttpMethod.POST,
                new HttpEntity<>("{\"action\":\"opened\"}", headers), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void webhookAcceptsValidSignature() throws Exception {
        String payload = "{\"action\":\"opened\"}";

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Hub-Signature-256", sign(payload));
        headers.set("X-GitHub-Event", "issues");

        ResponseEntity<JsonNode> response = rest.exchange("/api/webhooks/github", HttpMethod.POST,
                new HttpEntity<>(payload, headers), JsonNode.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().get("action").asText()).isEqualTo("opened");
    }

    @Test
    void webhookRejectsBadSignature() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Hub-Signature-256", "sha256=" + "0".repeat(64));

        ResponseEntity<String> response = rest.exchange("/api/webhooks/github", HttpMethod.POST,
                new HttpEntity<>("{\"action\":\"opened\"}", headers), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    private static String sign(String payload) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(WEBHOOK_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "sha256=" + HexFormat.of()
                .formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
    }
}
