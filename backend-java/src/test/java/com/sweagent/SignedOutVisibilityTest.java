package com.sweagent;

import com.sweagent.domain.Enums.AgentMode;
import com.sweagent.persistence.UserEntity;
import com.sweagent.persistence.UserRepository;
import com.sweagent.service.RunService;
import com.sweagent.service.RunService.RunOwner;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Files;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Signing out must hide runs, never reveal more of them.
 *
 * <p>The original rule was "anonymous means single-user local, so show
 * everything". That was true before sign-in existed, but once a GitHub OAuth
 * app is configured, being signed out is a deliberate state -- and falling
 * through to "show all" meant logging out displayed MORE than staying logged in,
 * including other people's runs.
 *
 * <p>Sign-in is deliberately left optional here ({@code required=false}) to
 * reproduce exactly that setup: login is possible, but not enforced.
 */
@SpringBootTest(properties = {
        "swe.auth.required=false",
        "swe.auth.github-client-id=test-client-id",
        "swe.auth.github-client-secret=test-client-secret",
        "swe.auth.secret-key=a-test-signing-secret-that-is-long-enough-for-hs256"
})
class SignedOutVisibilityTest {

    @DynamicPropertySource
    static void isolate(DynamicPropertyRegistry registry) throws Exception {
        var temp = Files.createTempDirectory("swe-signout-it");
        registry.add("spring.datasource.url",
                () -> "jdbc:h2:mem:signout_" + UUID.randomUUID().toString().replace("-", "")
                        + ";DB_CLOSE_DELAY=-1");
        registry.add("swe.workspace-root", () -> temp.resolve("workspaces").toString());
        registry.add("swe.agent.max-runs-per-hour", () -> "0");
    }

    @Autowired
    private RunService runService;

    @Autowired
    private UserRepository userRepository;

    private UserEntity createUser(String id) {
        UserEntity user = new UserEntity();
        user.setId(id);
        user.setUsername(id);
        user.setGithubId(Math.abs(id.hashCode()) + 1L);
        return userRepository.save(user);
    }

    @Test
    @DisplayName("a signed-out visitor sees no runs when signing in is possible")
    void signedOutSeesNothing() {
        UserEntity alice = createUser("usr_signout_a");
        runService.createRun("demo-org/demo-project", "Alice's work", "", null,
                AgentMode.ISSUE_RESOLUTION, null, null, "main",
                new RunOwner(alice.getId(), null));

        // null userId == signed out.
        assertThat(runService.listRuns(null, 50, 0))
                .as("logging out must hide runs, not reveal them")
                .isEmpty();
    }

    @Test
    void signedOutCannotOpenAnyIndividualRun() {
        UserEntity alice = createUser("usr_signout_b");
        String runId = runService.createRun("demo-org/demo-project", "Alice's work", "", null,
                AgentMode.ISSUE_RESOLUTION, null, null, "main",
                new RunOwner(alice.getId(), null)).getId();

        assertThat(runService.findRunFor(runId, null)).isEmpty();
        // Still reachable by the person it belongs to.
        assertThat(runService.findRunFor(runId, alice.getId())).isPresent();
    }

    @Test
    @DisplayName("even ownerless legacy runs are hidden while signed out")
    void signedOutCannotSeeLegacyRuns() {
        String legacy = runService.createRun("demo-org/demo-project", "Old run", "", null,
                AgentMode.ISSUE_RESOLUTION, null, null, "main",
                RunOwner.anonymous()).getId();

        assertThat(runService.findRunFor(legacy, null)).isEmpty();
    }

    @Test
    void signingBackInRestoresTheirOwnRuns() {
        UserEntity alice = createUser("usr_signout_c");
        String runId = runService.createRun("demo-org/demo-project", "Alice's work", "", null,
                AgentMode.ISSUE_RESOLUTION, null, null, "main",
                new RunOwner(alice.getId(), null)).getId();

        assertThat(runService.listRuns(null, 50, 0)).isEmpty();

        assertThat(runService.listRuns(alice.getId(), 50, 0))
                .extracting(run -> run.getId())
                .contains(runId);
    }
}
