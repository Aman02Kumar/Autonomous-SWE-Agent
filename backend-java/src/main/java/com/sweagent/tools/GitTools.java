package com.sweagent.tools;

import com.sweagent.config.AgentProperties;
import com.sweagent.tools.ProcessRunner.ProcessResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Real git operations on agent workspaces: branch, commit, diff, push.
 *
 * <p>Every invocation runs with credential prompting disabled and a hard
 * timeout. Without that, a push to a repository the agent cannot authenticate
 * against opens a terminal prompt (or a Credential Manager dialog on Windows)
 * and the run blocks forever instead of failing.
 */
@Component
public class GitTools {

    private static final Logger log = LoggerFactory.getLogger(GitTools.class);

    private final AgentProperties properties;
    private final ProcessRunner processRunner;

    public GitTools(AgentProperties properties, ProcessRunner processRunner) {
        this.properties = properties;
        this.processRunner = processRunner;
    }

    public boolean gitAvailable() {
        return processRunner.isOnPath("git");
    }

    private Map<String, String> nonInteractiveEnv() {
        Map<String, String> env = new HashMap<>();
        env.put("GIT_TERMINAL_PROMPT", "0");
        env.put("GIT_ASKPASS", "echo");
        env.put("SSH_ASKPASS", "echo");
        env.put("GCM_INTERACTIVE", "never");
        env.put("GIT_CONFIG_NOSYSTEM", "1");
        return env;
    }

    private ProcessResult git(Path workspace, long timeoutSeconds, String... args) {
        List<String> command = new ArrayList<>(List.of(
                "git",
                "-c", "user.name=" + properties.getGit().getAuthorName(),
                "-c", "user.email=" + properties.getGit().getAuthorEmail(),
                "-c", "core.autocrlf=false",
                "-c", "core.askPass=",
                "-c", "credential.helper=",
                "-c", "credential.interactive=never"
        ));
        command.addAll(List.of(args));
        return processRunner.run(workspace, command, nonInteractiveEnv(), timeoutSeconds);
    }

    private ProcessResult git(Path workspace, String... args) {
        return git(workspace, properties.getGit().getTimeoutSeconds(), args);
    }

    public boolean isRepo(Path workspace) {
        return gitAvailable() && git(workspace, "rev-parse", "--git-dir").success();
    }

    /**
     * Shallow-clone a repository into the workspace so the agent works on the
     * real code rather than a stand-in.
     *
     * <p>A token is injected only for the clone and stripped from the stored
     * remote afterwards, so it never lands in {@code .git/config}. Returns false
     * on any failure -- the caller decides whether to fall back, and must say so.
     */
    public boolean cloneRepo(Path workspace, String remoteUrl, String branch, String token) {
        if (!gitAvailable()) {
            log.warn("git is not on PATH; cannot clone {}", remoteUrl);
            return false;
        }
        if (remoteUrl == null || remoteUrl.isBlank()) {
            return false;
        }

        boolean hasToken = token != null && !token.isBlank();
        String authUrl = remoteUrl;
        if (hasToken && remoteUrl.startsWith("https://")) {
            authUrl = remoteUrl.replaceFirst("^https://", "https://x-access-token:" + token + "@");
        }

        List<String> args = new ArrayList<>(List.of("clone", "--depth", "1", "--quiet"));
        if (branch != null && !branch.isBlank()) {
            args.add("--branch");
            args.add(branch);
        }
        args.add(authUrl);
        args.add(".");

        try {
            // Clone runs in the (empty) workspace itself, hence the "." target.
            ProcessResult result = git(workspace, properties.getGit().getCloneTimeoutSeconds(),
                    args.toArray(String[]::new));

            if (!result.success()) {
                log.warn("Clone of {} failed: {}", remoteUrl,
                        redact(result.output(), token).lines().findFirst().orElse(""));
                return false;
            }

            // Replace the tokenised remote with the clean URL.
            git(workspace, "remote", "set-url", "origin", remoteUrl);
            log.info("Cloned {} (branch {}) into {}", remoteUrl,
                    branch == null || branch.isBlank() ? "default" : branch, workspace);
            return true;
        } catch (Exception e) {
            log.warn("Unexpected error cloning {}: {}", remoteUrl, redact(e.getMessage(), token));
            return false;
        }
    }

    /**
     * Initialise a repository with a baseline commit. Later diffs are computed
     * against that commit, so it must exist before the coder changes anything.
     */
    public boolean initRepo(Path workspace, String baseBranch) {
        if (!gitAvailable()) {
            log.warn("git is not on PATH; workspace {} will not be version controlled", workspace);
            return false;
        }
        if (isRepo(workspace)) {
            return true;
        }

        if (!git(workspace, "init", "-q").success()) {
            log.error("git init failed in {}", workspace);
            return false;
        }
        git(workspace, "checkout", "-q", "-B", baseBranch);
        git(workspace, "add", "-A");

        ProcessResult commit = git(workspace, "commit", "-q", "-m",
                "Baseline snapshot before autonomous agent run");
        if (!commit.success() && !commit.output().toLowerCase().contains("nothing to commit")) {
            log.warn("Baseline commit failed in {}: {}", workspace, commit.output());
        }
        log.info("Initialised git repo at {} on branch {}", workspace, baseBranch);
        return true;
    }

    public boolean createBranch(Path workspace, String branch) {
        if (!isRepo(workspace)) {
            return false;
        }
        boolean ok = git(workspace, "checkout", "-q", "-B", branch).success();
        if (ok) {
            log.info("Checked out working branch {}", branch);
        }
        return ok;
    }

    /** Stage everything and commit. Returns the SHA, or null when there was nothing to do. */
    public String commitAll(Path workspace, String message) {
        if (!isRepo(workspace)) {
            return null;
        }
        git(workspace, "add", "-A");

        ProcessResult commit = git(workspace, "commit", "-q", "-m", message);
        if (!commit.success()) {
            if (commit.output().toLowerCase().contains("nothing to commit")) {
                log.info("No changes to commit in {}", workspace);
            } else {
                log.error("Commit failed: {}", commit.output());
            }
            return null;
        }

        ProcessResult sha = git(workspace, "rev-parse", "HEAD");
        return sha.success() ? sha.output().strip() : null;
    }

    /**
     * How many commits the current branch is ahead of the base.
     *
     * <p>Opening a pull request with zero is rejected by GitHub as
     * "No commits between main and ...", so this is checked before the call
     * rather than surfacing a 422 to the user.
     */
    public int countCommitsAhead(Path workspace, String baseBranch) {
        if (!isRepo(workspace)) {
            return 0;
        }
        // Compare against the remote-tracking ref when present: the local base
        // branch may itself be ahead of, or behind, the remote.
        for (String base : List.of("origin/" + baseBranch, baseBranch)) {
            ProcessResult result = git(workspace, "rev-list", "--count", base + "..HEAD");
            if (result.success()) {
                try {
                    return Integer.parseInt(result.output().strip());
                } catch (NumberFormatException ignored) {
                    // Try the next ref spelling.
                }
            }
        }
        return 0;
    }

    /** Real unified diff of the working tree against HEAD. */
    public String diffAgainstHead(Path workspace) {
        if (!isRepo(workspace)) {
            return "";
        }
        git(workspace, "add", "-A");
        ProcessResult diff = git(workspace, "diff", "--cached", "HEAD");
        return diff.success() ? diff.output() : "";
    }

    public List<String> changedFiles(Path workspace) {
        if (!isRepo(workspace)) {
            return List.of();
        }
        ProcessResult status = git(workspace, "status", "--porcelain");
        if (!status.success()) {
            return List.of();
        }
        List<String> files = new ArrayList<>();
        for (String line : status.output().split("\n")) {
            String trimmed = line.strip();
            if (trimmed.isEmpty()) {
                continue;
            }
            String[] parts = trimmed.split("\\s+", 2);
            if (parts.length == 2) {
                files.add(parts[1].strip());
            }
        }
        return files;
    }

    /**
     * Push the working branch.
     *
     * <p>The token is injected into the remote URL only for the duration of the
     * push and the remote is removed afterwards, so the credential never lands
     * in the workspace's {@code .git/config}.
     */
    public boolean pushBranch(Path workspace, String branch, String remoteUrl, String token) {
        if (!isRepo(workspace)) {
            return false;
        }
        if (remoteUrl == null || remoteUrl.isBlank()) {
            log.error("No remote URL configured; cannot push branch {}", branch);
            return false;
        }

        boolean hasToken = token != null && !token.isBlank();
        if (!hasToken && remoteUrl.startsWith("https://")) {
            log.error("No GitHub token configured; refusing to attempt an unauthenticated push "
                    + "of {}. Set swe.github.token to enable pushing.", branch);
            return false;
        }

        String authUrl = remoteUrl;
        if (hasToken && remoteUrl.startsWith("https://")) {
            authUrl = remoteUrl.replaceFirst("^https://", "https://x-access-token:" + token + "@");
        }

        try {
            git(workspace, "remote", "remove", "swe-origin");
            if (!git(workspace, "remote", "add", "swe-origin", authUrl).success()) {
                log.error("Could not add remote for branch {}", branch);
                return false;
            }
            ProcessResult push = git(workspace, properties.getGit().getPushTimeoutSeconds(),
                    "push", "-q", "--set-upstream", "swe-origin", branch, "--force");
            if (!push.success()) {
                log.error("Push failed: {}", redact(push.output(), token));
                return false;
            }
            log.info("Pushed branch {} to remote", branch);
            return true;
        } finally {
            git(workspace, "remote", "remove", "swe-origin");
        }
    }

    /** Never let a tokenised URL reach the logs. */
    private static String redact(String text, String token) {
        if (token == null || token.isBlank() || text == null) {
            return text;
        }
        return text.replace(token, "***");
    }
}
