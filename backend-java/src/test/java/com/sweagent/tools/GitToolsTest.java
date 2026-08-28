package com.sweagent.tools;

import com.sweagent.config.AgentProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

@EnabledIf("gitIsInstalled")
class GitToolsTest {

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

    @Test
    @DisplayName("the working branch is a real branch, not just a string")
    void initialisesBranchesAndCommits() {
        fileTools.writeFileSafe(tempDir.toString(), "src/app.py", "def hello():\n    return 'hi'\n");

        assertThat(gitTools.initRepo(tempDir, "main")).isTrue();
        assertThat(gitTools.isRepo(tempDir)).isTrue();
        assertThat(gitTools.createBranch(tempDir, "fix/swe-test")).isTrue();

        // A clean tree has nothing to commit.
        assertThat(gitTools.commitAll(tempDir, "no-op")).isNull();

        fileTools.writeFileSafe(tempDir.toString(), "src/app.py", "def hello():\n    return 'hello there'\n");

        assertThat(gitTools.diffAgainstHead(tempDir))
                .contains("hello there")
                .contains("src/app.py");
        assertThat(gitTools.changedFiles(tempDir)).anyMatch(path -> path.contains("app.py"));

        String sha = gitTools.commitAll(tempDir, "fix: update greeting");
        assertThat(sha).isNotNull().hasSize(40);
        assertThat(gitTools.changedFiles(tempDir)).isEmpty();
    }

    @Test
    void refusesPushWithoutRemote() {
        fileTools.writeFileSafe(tempDir.toString(), "a.txt", "x");
        gitTools.initRepo(tempDir, "main");

        assertThat(gitTools.pushBranch(tempDir, "main", "", null)).isFalse();
    }

    @Test
    @DisplayName("an unauthenticated push fails fast instead of blocking on a prompt")
    void pushWithoutTokenNeverHangs() {
        fileTools.writeFileSafe(tempDir.toString(), "a.txt", "x");
        gitTools.initRepo(tempDir, "main");

        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            boolean pushed = gitTools.pushBranch(
                    tempDir, "main", "https://github.com/nonexistent-org/nope.git", null);
            assertThat(pushed).isFalse();
        });
    }

    @Test
    void reportsNonRepositoryDirectoriesGracefully() {
        assertThat(gitTools.isRepo(tempDir)).isFalse();
        assertThat(gitTools.diffAgainstHead(tempDir)).isEmpty();
        assertThat(gitTools.changedFiles(tempDir)).isEmpty();
        assertThat(gitTools.commitAll(tempDir, "nothing")).isNull();
    }
}
