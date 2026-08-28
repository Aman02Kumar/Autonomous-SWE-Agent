package com.sweagent.tools;

import com.sweagent.config.AgentProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * Cloning the repository the user actually selected.
 *
 * <p>Uses a local bare repository as the remote, so the test needs no network
 * and cannot be flaky.
 */
@EnabledIf("gitIsInstalled")
class GitCloneTest {

    @TempDir
    Path tempDir;

    private FileTools fileTools;
    private GitTools gitTools;

    static boolean gitIsInstalled() {
        return new ProcessRunner().isOnPath("git");
    }

    @BeforeEach
    void setUp() {
        fileTools = new FileTools();
        gitTools = new GitTools(new AgentProperties(), new ProcessRunner());
    }

    /** Build a real repository we can clone from, without touching the network. */
    private Path createOriginRepo() throws Exception {
        Path origin = tempDir.resolve("origin");
        Files.createDirectories(origin);

        fileTools.writeFileSafe(origin.toString(), "src/app.py",
                "def greet():\n    return 'hello'\n");
        fileTools.writeFileSafe(origin.toString(), "README.md", "# Origin project\n");

        gitTools.initRepo(origin, "main");
        return origin;
    }

    @Test
    @DisplayName("the clone carries the real repository's files, not a stand-in")
    void clonesRealRepositoryContents() throws Exception {
        Path origin = createOriginRepo();
        Path workspace = tempDir.resolve("workspace");
        Files.createDirectories(workspace);

        boolean cloned = gitTools.cloneRepo(
                workspace, origin.toUri().toString(), "main", null);

        assertThat(cloned).isTrue();
        assertThat(Files.exists(workspace.resolve("src/app.py"))).isTrue();
        assertThat(Files.readString(workspace.resolve("src/app.py"))).contains("def greet");
        assertThat(gitTools.isRepo(workspace)).isTrue();
    }

    @Test
    void clonedWorkspaceSupportsBranchingAndDiffing() throws Exception {
        Path origin = createOriginRepo();
        Path workspace = tempDir.resolve("ws2");
        Files.createDirectories(workspace);

        assertThat(gitTools.cloneRepo(workspace, origin.toUri().toString(), "main", null)).isTrue();
        assertThat(gitTools.createBranch(workspace, "fix/swe-test")).isTrue();

        fileTools.writeFileSafe(workspace.toString(), "src/app.py",
                "def greet():\n    return 'hello world'\n");

        assertThat(gitTools.diffAgainstHead(workspace)).contains("hello world");
        assertThat(gitTools.commitAll(workspace, "fix: greeting")).isNotNull();
    }

    @Test
    @DisplayName("an unreachable remote fails fast instead of hanging on credentials")
    void failedCloneReturnsFalseQuickly() throws Exception {
        Path workspace = tempDir.resolve("ws3");
        Files.createDirectories(workspace);

        assertTimeoutPreemptively(Duration.ofSeconds(45), () -> {
            boolean cloned = gitTools.cloneRepo(
                    workspace, "https://github.com/nonexistent-org-xyz/nope.git", "main", null);
            assertThat(cloned).isFalse();
        });
    }

    @Test
    @DisplayName("a branch identical to base reports zero commits ahead")
    void countsCommitsAheadOfBase() throws Exception {
        Path origin = createOriginRepo();
        Path workspace = tempDir.resolve("ws-ahead");
        Files.createDirectories(workspace);

        assertThat(gitTools.cloneRepo(workspace, origin.toUri().toString(), "main", null)).isTrue();
        gitTools.createBranch(workspace, "fix/swe-test");

        // Nothing changed yet: opening a pull request here is what GitHub
        // rejects with "No commits between main and fix/...".
        assertThat(gitTools.countCommitsAhead(workspace, "main")).isZero();

        fileTools.writeFileSafe(workspace.toString(), "src/app.py", "def greet():\n    return 'hi!'\n");
        gitTools.commitAll(workspace, "fix: greeting");

        assertThat(gitTools.countCommitsAhead(workspace, "main")).isEqualTo(1);
    }

    @Test
    void blankRemoteIsRejected() throws Exception {
        Path workspace = tempDir.resolve("ws4");
        Files.createDirectories(workspace);

        assertThat(gitTools.cloneRepo(workspace, "", "main", null)).isFalse();
        assertThat(gitTools.cloneRepo(workspace, null, "main", null)).isFalse();
    }
}
