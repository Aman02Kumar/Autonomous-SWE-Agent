package com.sweagent.graph;

import com.sweagent.agents.AnalyzerAgent;
import com.sweagent.agents.CoderAgent;
import com.sweagent.agents.DebuggerAgent;
import com.sweagent.agents.ExplorerAgent;
import com.sweagent.agents.PlannerAgent;
import com.sweagent.agents.ReviewerAgent;
import com.sweagent.agents.TesterAgent;
import com.sweagent.config.AgentProperties;
import com.sweagent.domain.AgentState;
import com.sweagent.domain.Enums.LogLevel;
import com.sweagent.domain.Enums.RunStatus;
import com.sweagent.domain.Models.TestResult;
import com.sweagent.tools.GitHubTools;
import com.sweagent.tools.GitTools;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The agent state machine.
 *
 * <p>Replaces LangGraph, which has no official JVM port. The graph is small
 * enough -- nine nodes and three conditional routers -- that an explicit
 * dispatch loop is clearer than a framework, and it keeps checkpointing under
 * our control (see {@code RunService}, which persists after every node).
 *
 * <pre>
 *   planner -> explorer -> analyzer -> coder -> tester
 *                                        ^        |
 *                                        |     [failing &amp; budget left] -> debugger -+
 *                                        |                                          |
 *                                        +--- [review rejected &amp; budget left] --+   |
 *                                                                               |   |
 *                                        reviewer &lt;----------------------------+---+
 *                                            |
 *                                     human_approval  (pauses here)
 *                                            |
 *                                        create_pr
 * </pre>
 */
@Component
public class SweGraph {

    private static final Logger log = LoggerFactory.getLogger(SweGraph.class);

    public enum Node {
        PLANNER, EXPLORER, ANALYZER, CODER, TESTER, DEBUGGER, REVIEWER, HUMAN_APPROVAL, CREATE_PR, END;

        public String nodeName() {
            return name().toLowerCase();
        }
    }

    /** Guards against a pathological cycle regardless of the per-stage budgets. */
    private static final int MAX_TRANSITIONS = 60;

    private final PlannerAgent planner;
    private final ExplorerAgent explorer;
    private final AnalyzerAgent analyzer;
    private final CoderAgent coder;
    private final TesterAgent tester;
    private final DebuggerAgent debugger;
    private final ReviewerAgent reviewer;
    private final GitTools gitTools;
    private final GitHubTools gitHubTools;
    private final AgentProperties properties;

    public SweGraph(PlannerAgent planner, ExplorerAgent explorer, AnalyzerAgent analyzer,
                    CoderAgent coder, TesterAgent tester, DebuggerAgent debugger,
                    ReviewerAgent reviewer, GitTools gitTools, GitHubTools gitHubTools,
                    AgentProperties properties) {
        this.planner = planner;
        this.explorer = explorer;
        this.analyzer = analyzer;
        this.coder = coder;
        this.tester = tester;
        this.debugger = debugger;
        this.reviewer = reviewer;
        this.gitTools = gitTools;
        this.gitHubTools = gitHubTools;
        this.properties = properties;
    }

    /**
     * Run the graph from the planner until it pauses at the human gate or ends.
     *
     * @param onNodeComplete invoked after each node, for checkpointing and streaming
     */
    public AgentState execute(AgentState state, Consumer<NodeEvent> onNodeComplete) {
        return execute(state, onNodeComplete, () -> false);
    }

    /**
     * @param cancelRequested checked between nodes. Cancelling here rather than
     *                        killing the thread means a patch is never interrupted
     *                        half-written, leaving a corrupted workspace.
     */
    public AgentState execute(AgentState state, Consumer<NodeEvent> onNodeComplete,
                              java.util.function.BooleanSupplier cancelRequested) {
        // An empty workspace has nothing to plan against. Running the full graph
        // produces a plan for nothing, a diagnosis of "unspecified location", and
        // a test run of zero tests -- all of it noise that looks like real work.
        if (state.getRepoFileTree().isEmpty()) {
            String reason = "The repository contains no files, so there is nothing to analyse. "
                    + "Check that the branch is correct and the repository is not empty.";
            log.warn("Run {}: {}", state.getRunId(), reason);
            state.setStatus(RunStatus.FAILED);
            state.setError(reason);
            state.setCurrentStep("failed");
            state.log("System", reason, LogLevel.ERROR);
            if (onNodeComplete != null) {
                onNodeComplete.accept(new NodeEvent(Node.END, state));
            }
            return state;
        }

        Node current = Node.PLANNER;
        int transitions = 0;

        while (current != Node.END && transitions++ < MAX_TRANSITIONS) {
            // Check before each node, so a cancel takes effect at the next
            // boundary instead of after the whole graph finishes.
            if (cancelRequested.getAsBoolean()) {
                throw new com.sweagent.service.RunService.RunCancelledException(
                        "Cancelled before " + current.nodeName());
            }

            state = runNode(current, state);

            if (onNodeComplete != null) {
                onNodeComplete.accept(new NodeEvent(current, state));
            }

            // The human gate is a real stop: nothing proceeds without approval.
            if (current == Node.HUMAN_APPROVAL && !state.isHumanApproved()) {
                return state;
            }
            current = nextNode(current, state);
        }

        if (transitions >= MAX_TRANSITIONS) {
            log.error("Run {} exceeded {} transitions; aborting to avoid a cycle.",
                    state.getRunId(), MAX_TRANSITIONS);
            state.setStatus(RunStatus.FAILED);
            state.setError("Graph exceeded the maximum transition budget.");
        }
        return state;
    }

    public record NodeEvent(Node node, AgentState state) {
    }

    AgentState runNode(Node node, AgentState state) {
        return switch (node) {
            case PLANNER -> planner.run(state);
            case EXPLORER -> explorer.run(state);
            case ANALYZER -> analyzer.run(state);
            case CODER -> coder.run(state);
            case TESTER -> tester.run(state);
            case DEBUGGER -> debugger.run(state);
            case REVIEWER -> reviewer.run(state);
            case HUMAN_APPROVAL -> humanApproval(state);
            case CREATE_PR -> createPullRequest(state);
            case END -> state;
        };
    }

    // ---------------------------------------------------------------- routing

    Node nextNode(Node current, AgentState state) {
        return switch (current) {
            case PLANNER -> Node.EXPLORER;
            case EXPLORER -> Node.ANALYZER;
            case ANALYZER -> Node.CODER;
            case CODER -> Node.TESTER;
            case TESTER -> routeAfterTester(state);
            case DEBUGGER -> Node.TESTER;
            case REVIEWER -> routeAfterReviewer(state);
            case HUMAN_APPROVAL -> state.isHumanApproved() ? Node.CREATE_PR : Node.END;
            case CREATE_PR, END -> Node.END;
        };
    }

    Node routeAfterTester(AgentState state) {
        TestResult last = state.lastTestResult();
        if (last != null && last.passed()) {
            return Node.REVIEWER;
        }
        if (last != null && last.unverified()) {
            // An empty suite is not a defect. Sending the debugger after it burns
            // three model calls "fixing" a failure that never happened, then
            // presents the result as if verification had taken place.
            log.warn("Run {} found no tests to run; skipping the debug loop. "
                    + "These changes are UNVERIFIED.", state.getRunId());
            return Node.REVIEWER;
        }
        if (state.getDebugAttempts() < state.getMaxDebugAttempts()) {
            return Node.DEBUGGER;
        }
        // Budget exhausted with tests still red. Still go through review: a human
        // approving a failing patch needs the risk assessment most of all.
        log.warn("Run {} exhausted {} debug attempts with failing tests; routing to review.",
                state.getRunId(), state.getMaxDebugAttempts());
        return Node.REVIEWER;
    }

    Node routeAfterReviewer(AgentState state) {
        if (state.getReview() != null && state.getReview().approved()) {
            return Node.HUMAN_APPROVAL;
        }
        int max = state.getMaxReviewAttempts() > 0
                ? state.getMaxReviewAttempts()
                : properties.getAgent().getMaxReviewAttempts();
        return state.getReviewAttempts() < max ? Node.CODER : Node.HUMAN_APPROVAL;
    }

    // ------------------------------------------------------------------ nodes

    AgentState humanApproval(AgentState state) {
        log.info("--- [Human Gate] Run {} awaiting signoff ---", state.getRunId());
        state.setCurrentStep("human_approval");
        if (!state.isHumanApproved()) {
            state.setStatus(RunStatus.AWAITING_APPROVAL);
            state.log("System Gate",
                    "Workflow paused. Awaiting human approval before creating a pull request.",
                    LogLevel.INFO);
        }
        return state;
    }

    /**
     * Commit, push, and open a real draft pull request.
     *
     * <p>Reachable only once {@code humanApproved} is set. Each step degrades
     * explicitly rather than reporting a success that did not happen.
     */
    public AgentState createPullRequest(AgentState state) {
        log.info("--- [GitHub PR] Opening draft pull request for {} ---", state.getRepoName());
        state.setCurrentStep("create_pr");

        String repoName = state.getRepoName() == null ? "" : state.getRepoName();
        String owner;
        String repo;
        if (repoName.contains("/")) {
            String[] parts = repoName.split("/", 2);
            owner = parts[0];
            repo = parts[1];
        } else {
            owner = properties.getGithub().getDefaultOwner();
            repo = repoName.isBlank() ? "unknown-repo" : repoName;
        }

        Path workspace = Path.of(state.getWorkspacePath());
        String branch = state.getWorkingBranch();

        // 1. Commit.
        String sha = gitTools.commitAll(workspace,
                "fix: %s\n\nAutomated fix by the Autonomous SWE Agent.".formatted(state.getIssueTitle()));
        if (sha != null) {
            state.log("Git", "Committed changes as %s on %s".formatted(sha.substring(0, 8), branch),
                    LogLevel.SUCCESS);
        } else {
            state.log("Git", "No file changes to commit.", LogLevel.WARNING);
        }

        // 2. Stop if there is nothing to propose. GitHub rejects an empty pull
        // request with a 422, so check here and give a reason the user can act on
        // instead of surfacing a raw API error.
        int commitsAhead = gitTools.countCommitsAhead(workspace, state.getBaseBranch());
        if (commitsAhead == 0) {
            String reason = "No pull request was created: the working branch is identical to "
                    + state.getBaseBranch() + ". The agent did not change any files"
                    + (state.getModifiedPatches().isEmpty()
                    ? " (no patches were applied)."
                    : ", although " + state.getModifiedPatches().size()
                    + " patch(es) were reported as applied.");

            log.warn("Run {}: {}", state.getRunId(), reason);
            state.setStatus(RunStatus.FAILED);
            state.setError(reason);
            state.setCurrentStep("completed");
            state.log("GitHub Integration", reason, LogLevel.WARNING);
            return state;
        }

        // 3. Push. Without this the pull request would reference a nonexistent head.
        String remoteUrl = state.getRepoUrl() == null || state.getRepoUrl().isBlank()
                ? "https://github.com/%s/%s.git".formatted(owner, repo)
                : state.getRepoUrl();

        // The token recorded on the run: whoever started it, not whoever is
        // calling now, and not the operator when a real user is signed in.
        String token = state.getGithubToken() != null && !state.getGithubToken().isBlank()
                ? state.getGithubToken()
                : properties.getGithub().getToken();

        boolean pushed = gitTools.pushBranch(workspace, branch, remoteUrl, token);
        state.log("Git",
                pushed ? "Pushed branch %s to %s/%s".formatted(branch, owner, repo)
                        : "Could not push %s. The pull request will fail unless the branch "
                        .formatted(branch) + "already exists on the remote.",
                pushed ? LogLevel.SUCCESS : LogLevel.WARNING);

        // 3. Open the draft pull request.
        try {
            var result = gitHubTools.createDraftPullRequest(owner, repo,
                    "Fix: " + state.getIssueTitle(), buildPrBody(state), branch,
                    state.getBaseBranch(), token);

            state.setPrUrl(result.htmlUrl());
            state.setPrNumber(result.number());
            state.setStatus(RunStatus.COMPLETED);
            state.setCurrentStep("completed");
            state.log("GitHub Integration",
                    result.simulated()
                            ? "Simulated pull request only - no pull request was created. "
                            + "Configure a GitHub token to open real ones."
                            : "Created draft pull request #%d: %s".formatted(
                            result.number(), result.htmlUrl()),
                    result.simulated() ? LogLevel.WARNING : LogLevel.SUCCESS,
                    Map.of("pr_url", String.valueOf(result.htmlUrl()),
                            "simulated", result.simulated()));
        } catch (Exception e) {
            log.error("Pull request creation failed for run {}: {}", state.getRunId(), e.getMessage(), e);
            state.setStatus(RunStatus.FAILED);
            state.setError("Pull request creation failed: " + e.getMessage());
            state.log("GitHub Integration",
                    "Pull request creation failed: " + e.getMessage(), LogLevel.ERROR);
        }
        return state;
    }

    private String buildPrBody(AgentState state) {
        return """
                ## Autonomous SWE Agent - Automated Fix

                ### Problem
                %s

                ### Root Cause & Analysis
                %s

                ### Solution Summary
                %s

                ### Review Scorecard
                - **Quality Score**: %s/10
                - **Security Assessment**: %s
                - **Tests**: %s
                - **Reasoning mode**: %s
                """.formatted(
                state.getIssueTitle(),
                state.getAnalysis() == null ? "See commit history." : state.getAnalysis().rootCause(),
                state.getPlan() == null ? "Applied surgical fixes." : state.getPlan().problemSummary(),
                state.getReview() == null ? "not reviewed" : state.getReview().qualityScore(),
                state.getReview() == null ? "NOT ASSESSED"
                        : state.getReview().riskAssessment().value().toUpperCase(),
                describeTests(state),
                state.getLlmMode().value());
    }

    private String describeTests(AgentState state) {
        TestResult last = state.lastTestResult();
        if (last == null) {
            return "no tests were executed";
        }
        return "%d/%d %s (%s, %s sandbox)".formatted(
                last.passedTests(), last.totalTests(),
                last.passed() ? "passed" : "FAILED",
                last.framework(), last.sandboxMode().value());
    }
}
