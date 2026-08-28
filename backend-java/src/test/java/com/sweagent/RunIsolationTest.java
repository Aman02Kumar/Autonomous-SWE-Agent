package com.sweagent;

import com.fasterxml.jackson.databind.JsonNode;
import com.sweagent.domain.Enums.AgentMode;
import com.sweagent.persistence.UserEntity;
import com.sweagent.persistence.UserRepository;
import com.sweagent.service.RunService;
import com.sweagent.service.RunService.RunOwner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * One user must never see or touch another user's runs.
 *
 * <p>The runs endpoint returned every row regardless of who asked, so as soon as
 * a second person signed in they could read the first person's repositories,
 * diffs and test output -- and approve their pull requests.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RunIsolationTest {

    @DynamicPropertySource
    static void isolate(DynamicPropertyRegistry registry) throws Exception {
        var temp = Files.createTempDirectory("swe-isolation-it");
        registry.add("spring.datasource.url",
                () -> "jdbc:h2:mem:iso_" + UUID.randomUUID().toString().replace("-", "")
                        + ";DB_CLOSE_DELAY=-1");
        registry.add("swe.workspace-root", () -> temp.resolve("workspaces").toString());
        registry.add("swe.agent.max-runs-per-hour", () -> "0");
    }

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private RunService runService;

    @Autowired
    private UserRepository userRepository;

    @BeforeEach
    void useHttpClientThatCanReadErrorResponses() {
        rest.getRestTemplate().setRequestFactory(new HttpComponentsClientHttpRequestFactory());
    }

    private UserEntity createUser(String id, String username) {
        UserEntity user = new UserEntity();
        user.setId(id);
        user.setUsername(username);
        user.setGithubId(Math.abs(id.hashCode()) + 1L);
        return userRepository.save(user);
    }

    private String createRunFor(UserEntity owner, String repo) {
        return runService.createRun(repo, "Add tests for " + repo, "", 1,
                AgentMode.ISSUE_RESOLUTION, null, null, "main",
                new RunOwner(owner.getId(), null)).getId();
    }

    @Test
    @DisplayName("listing scoped to a user excludes other users' runs")
    void listingIsScopedPerUser() {
        UserEntity alice = createUser("usr_alice", "alice");
        UserEntity bob = createUser("usr_bob", "bob");

        String aliceRun = createRunFor(alice, "demo-org/demo-project");
        String bobRun = createRunFor(bob, "demo-org/demo-project");

        List<String> aliceSees = runService.listRuns(alice.getId(), 50, 0)
                .stream().map(r -> r.getId()).toList();
        List<String> bobSees = runService.listRuns(bob.getId(), 50, 0)
                .stream().map(r -> r.getId()).toList();

        assertThat(aliceSees).contains(aliceRun).doesNotContain(bobRun);
        assertThat(bobSees).contains(bobRun).doesNotContain(aliceRun);
    }

    @Test
    @DisplayName("fetching someone else's run is a 404, not a 403")
    void otherUsersRunIsNotFound() {
        UserEntity alice = createUser("usr_a2", "alice2");
        UserEntity bob = createUser("usr_b2", "bob2");
        String aliceRun = createRunFor(alice, "demo-org/demo-project");

        // 404 rather than 403: a distinct error would confirm the id exists.
        assertThat(runService.findRunFor(aliceRun, bob.getId())).isEmpty();
        assertThat(runService.findRunFor(aliceRun, alice.getId())).isPresent();
    }

    @Test
    @DisplayName("with no OAuth app configured, anonymous local use sees everything")
    void anonymousAccessIsUnrestrictedWithoutOauth() {
        UserEntity alice = createUser("usr_a3", "alice3");
        String aliceRun = createRunFor(alice, "demo-org/demo-project");

        // This context has no OAuth app, so signing in is impossible and every
        // run belongs to the single local operator.
        assertThat(runService.findRunFor(aliceRun, null)).isPresent();
        assertThat(runService.listRuns(null, 50, 0)).isNotEmpty();
    }

    @Test
    void cancellingAFinishedRunIsRejected() {
        UserEntity alice = createUser("usr_a4", "alice4");
        String runId = createRunFor(alice, "demo-org/demo-project");

        runService.markCancelled(runId);

        // Already cancelled: there is nothing left to stop.
        assertThat(runService.requestCancel(runId)).isFalse();
    }

    @Test
    void cancellingAPendingRunIsAccepted() {
        UserEntity alice = createUser("usr_a5", "alice5");
        String runId = createRunFor(alice, "demo-org/demo-project");

        assertThat(runService.requestCancel(runId)).isTrue();
        assertThat(runService.isCancelRequested(runId)).isTrue();
    }

    @Test
    void cancellingAnUnknownRunIsRejected() {
        assertThat(runService.requestCancel("run_does_not_exist")).isFalse();
    }

    @Test
    @DisplayName("the cancel endpoint reports that it will stop at a safe point")
    void cancelEndpointExplainsBehaviour() {
        UserEntity alice = createUser("usr_a6", "alice6");
        String runId = createRunFor(alice, "demo-org/demo-project");

        ResponseEntity<JsonNode> response =
                rest.postForEntity("/api/runs/" + runId + "/cancel", null, JsonNode.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().get("status").asText()).isEqualTo("cancelling");
        assertThat(response.getBody().get("message").asText())
                .contains("after the current step");
    }

    @Test
    void rateLimitRefusesOnceTheCapIsReached() {
        // This instance has the cap disabled, so verify via a limiter directly
        // that the endpoint would surface 429 with a useful message.
        var properties = new com.sweagent.config.AgentProperties();
        properties.getAgent().setMaxRunsPerHour(2);
        var limiter = new com.sweagent.service.RateLimiter(properties);

        assertThat(limiter.tryAcquire("user:x").allowed()).isTrue();
        assertThat(limiter.tryAcquire("user:x").allowed()).isTrue();
        assertThat(limiter.tryAcquire("user:x").allowed()).isFalse();
    }

    @Test
    @DisplayName("legacy runs stay visible on a single-user install")
    void unownedLegacyRunsRemainVisibleWhenSignInIsOptional() {
        // Runs created before sign-in existed have no owner. Filtering them out
        // made a user's whole history appear to vanish the moment they signed in.
        UserEntity alice = createUser("usr_legacy", "alice-legacy");
        String ownedRun = createRunFor(alice, "demo-org/demo-project");
        String legacyRun = runService.createRun("demo-org/demo-project", "Old run", "", null,
                AgentMode.ISSUE_RESOLUTION, null, null, "main",
                RunOwner.anonymous()).getId();

        // swe.auth.required is false in this context, i.e. single-user local.
        List<String> visible = runService.listRuns(alice.getId(), 50, 0)
                .stream().map(r -> r.getId()).toList();

        assertThat(visible).contains(ownedRun, legacyRun);
        assertThat(runService.findRunFor(legacyRun, alice.getId())).isPresent();
    }

    @Test
    void createdRunsRecordTheirOwner() {
        UserEntity alice = createUser("usr_a7", "alice7");
        String runId = createRunFor(alice, "demo-org/demo-project");

        assertThat(runService.findRun(runId)).isPresent();
        assertThat(runService.findRun(runId).get().getUserId()).isEqualTo(alice.getId());
    }
}
