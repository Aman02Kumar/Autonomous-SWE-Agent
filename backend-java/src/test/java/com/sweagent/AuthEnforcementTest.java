package com.sweagent;

import com.fasterxml.jackson.databind.JsonNode;
import com.sweagent.api.AuthInterceptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * With sign-in enforced, anonymous callers must be turned away.
 *
 * <p>The login endpoints existed for a while without anything enforcing them:
 * sessions worked, and every request still succeeded unauthenticated. These
 * tests pin the enforcement so that cannot regress.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "swe.auth.required=true",
                // OAuth must look configured, or /me falls back to the dev stub.
                "swe.auth.github-client-id=test-client-id",
                "swe.auth.github-client-secret=test-client-secret",
                "swe.auth.secret-key=a-test-signing-secret-that-is-long-enough-for-hs256",
                "swe.auth.allow-weak-secret=false"
        })
class AuthEnforcementTest {

    @DynamicPropertySource
    static void isolate(DynamicPropertyRegistry registry) throws Exception {
        var temp = Files.createTempDirectory("swe-auth-it");
        registry.add("spring.datasource.url",
                () -> "jdbc:h2:mem:auth_" + UUID.randomUUID().toString().replace("-", "")
                        + ";DB_CLOSE_DELAY=-1");
        registry.add("swe.workspace-root", () -> temp.resolve("workspaces").toString());
    }

    @Autowired
    private TestRestTemplate rest;

    @LocalServerPort
    private int port;

    @Autowired
    private com.sweagent.service.RunService runService;

    @Autowired
    private com.sweagent.persistence.UserRepository userRepository;

    @BeforeEach
    void useHttpClientThatCanReadErrorResponses() {
        rest.getRestTemplate().setRequestFactory(new HttpComponentsClientHttpRequestFactory());
    }

    @Test
    @DisplayName("starting a run without signing in is rejected")
    void anonymousCannotStartRuns() {
        ResponseEntity<JsonNode> response = rest.postForEntity("/api/runs", Map.of(
                "repo_name", "someone/private-repo",
                "issue_title", "Do something expensive"
        ), JsonNode.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().get("error").asText()).isEqualTo("authentication_required");
        // The refusal must say how to fix it.
        assertThat(response.getBody().get("login_url").asText()).contains("/api/auth/github/login");
    }

    @Test
    void anonymousCannotListOrApproveRuns() {
        assertThat(rest.getForEntity("/api/runs", JsonNode.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(rest.postForEntity("/api/runs/run_x/approve", null, JsonNode.class)
                .getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(rest.getForEntity("/api/repos", JsonNode.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("login and health endpoints stay open, or nobody could ever sign in")
    void publicEndpointsRemainReachable() {
        assertThat(rest.getForEntity("/", JsonNode.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(rest.getForEntity("/api/settings", JsonNode.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(rest.getForEntity("/api/auth/status", JsonNode.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(rest.getForEntity("/actuator/health", JsonNode.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
    }

    @Test
    void settingsReportThatSignInIsEnforced() {
        ResponseEntity<JsonNode> response = rest.getForEntity("/api/settings", JsonNode.class);

        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().get("auth_mode").asText()).isEqualTo("oauth-enforced");
    }

    @Test
    @DisplayName("a garbage session token is refused, not treated as a user")
    void invalidSessionTokenIsRejected() {
        org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
        headers.setBearerAuth("not.a.real.jwt");

        ResponseEntity<JsonNode> response = rest.exchange("/api/runs",
                org.springframework.http.HttpMethod.GET,
                new org.springframework.http.HttpEntity<>(headers), JsonNode.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("the login redirect is built correctly, spaces in scopes included")
    void loginRedirectsToGithubWithEncodedScopes() throws Exception {
        // A client that does NOT follow the redirect, so the Location header can
        // be inspected without actually calling GitHub.
        HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();

        HttpResponse<String> response = client.send(
                HttpRequest.newBuilder(URI.create(
                        "http://localhost:" + port + "/api/auth/github/login")).build(),
                HttpResponse.BodyHandlers.ofString());

        // The scope "read:user repo" contains a space. Building the URL as if the
        // values were already percent-encoded threw IllegalArgumentException and
        // turned every sign-in attempt into a 500.
        assertThat(response.statusCode()).isEqualTo(302);

        String location = response.headers().firstValue("Location").orElseThrow();
        assertThat(location).startsWith("https://github.com/login/oauth/authorize");
        assertThat(location).contains("client_id=test-client-id");
        // The space must arrive encoded. A colon needs no encoding in a query
        // value, so "read:user%20repo" is correct and GitHub accepts it.
        assertThat(location).contains("scope=read:user%20repo");
        assertThat(location).doesNotContain("read:user repo");
        assertThat(location).contains("state=");
    }

    @Test
    @DisplayName("with sign-in enforced, unowned runs are hidden from everyone")
    void unownedRunsAreHiddenWhenSignInIsEnforced() {
        // The convenience that keeps legacy runs visible on a single-user install
        // must NOT apply once the deployment is shared: an unowned run could be
        // anyone's, and showing it to everybody would leak another person's work.
        var alice = new com.sweagent.persistence.UserEntity();
        alice.setId("usr_enforced");
        alice.setUsername("alice");
        alice.setGithubId(4242L);
        userRepository.save(alice);

        String unowned = runService.createRun("demo-org/demo-project", "Ownerless", "", null,
                com.sweagent.domain.Enums.AgentMode.ISSUE_RESOLUTION, null, null, "main",
                com.sweagent.service.RunService.RunOwner.anonymous()).getId();

        assertThat(runService.listRuns(alice.getId(), 50, 0)).isEmpty();
        assertThat(runService.findRunFor(unowned, alice.getId())).isEmpty();
    }

    @Test
    void publicPathMatchingIsExactWhereItNeedsToBe() {
        assertThat(AuthInterceptor.isPublic("/")).isTrue();
        assertThat(AuthInterceptor.isPublic("/api/settings")).isTrue();
        assertThat(AuthInterceptor.isPublic("/api/auth/github/login")).isTrue();

        // These must NOT be public just because they start similarly.
        assertThat(AuthInterceptor.isPublic("/api/runs")).isFalse();
        assertThat(AuthInterceptor.isPublic("/api/settings/secret")).isFalse();
        assertThat(AuthInterceptor.isPublic("/api/repos")).isFalse();
    }
}
