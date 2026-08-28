package com.sweagent.domain;

import com.sweagent.domain.Enums.AgentMode;
import com.sweagent.domain.Enums.LlmMode;
import com.sweagent.domain.Enums.LogLevel;
import com.sweagent.domain.Enums.RunStatus;
import com.sweagent.domain.Models.AgentLogEntry;
import com.sweagent.domain.Models.CodeAnalysis;
import com.sweagent.domain.Models.CodeReview;
import com.sweagent.domain.Models.ExecutionPlan;
import com.sweagent.domain.Models.FilePatch;
import com.sweagent.domain.Models.TestResult;

import java.util.ArrayList;
import java.util.List;

/**
 * The state threaded through every node of the agent graph.
 *
 * <p>Deliberately mutable, mirroring the Python {@code AgentState} TypedDict that
 * each node updates in place. It is confined to a single run executing on one
 * thread, so it is never shared across requests.
 */
public class AgentState {

    // Identity
    private String runId;
    private AgentMode mode = AgentMode.ISSUE_RESOLUTION;
    private String repoUrl = "";
    private String repoName = "";
    private String baseBranch = "main";
    private String workingBranch = "";
    private String workspacePath = "";

    // Task
    private Integer issueId;
    private String issueTitle = "";
    private String issueBody = "";
    private String userPrompt;

    // Discovery & plan
    private List<String> repoFileTree = new ArrayList<>();
    private List<String> relevantFiles = new ArrayList<>();
    private ExecutionPlan plan;
    private CodeAnalysis analysis;

    // Coding
    private List<FilePatch> modifiedPatches = new ArrayList<>();
    private String gitDiff = "";

    // Test & self-healing
    private List<TestResult> testResults = new ArrayList<>();
    private int debugAttempts;
    private int maxDebugAttempts = 3;

    // Review & PR
    private CodeReview review;
    private int reviewAttempts;
    private int maxReviewAttempts = 2;
    private boolean humanApproved;
    private String prUrl;
    private Integer prNumber;

    // Lifecycle
    private String currentStep = "pending";
    private RunStatus status = RunStatus.PENDING;
    private List<AgentLogEntry> logs = new ArrayList<>();
    private String error;
    private LlmMode llmMode = LlmMode.MOCK;

    /**
     * True only when this run operates on the bundled sample repository.
     *
     * <p>Gates the scripted walkthrough fixtures. Those patches target specific
     * files in the sample; serving them for a real project writes fabricated
     * code into it.
     */
    private boolean demoWorkspace;

    /** Who started this run, when sign-in is in use. */
    private String userId;

    /**
     * The GitHub credential this run acts with.
     *
     * <p>Held on the run rather than read from configuration at push time, so a
     * run always uses the token of whoever started it -- never a later caller's,
     * and never the operator's when a real user is signed in.
     */
    private String githubToken;

    /** Append an entry to the run's activity stream. */
    public void log(String agent, String message, LogLevel level) {
        logs.add(AgentLogEntry.of(agent, message, level));
    }

    public void log(String agent, String message, LogLevel level, java.util.Map<String, Object> metadata) {
        logs.add(AgentLogEntry.of(agent, message, level, metadata));
    }

    public TestResult lastTestResult() {
        return testResults.isEmpty() ? null : testResults.get(testResults.size() - 1);
    }

    // --- accessors -----------------------------------------------------------

    public String getRunId() { return runId; }
    public void setRunId(String runId) { this.runId = runId; }

    public AgentMode getMode() { return mode; }
    public void setMode(AgentMode mode) { this.mode = mode; }

    public String getRepoUrl() { return repoUrl; }
    public void setRepoUrl(String repoUrl) { this.repoUrl = repoUrl; }

    public String getRepoName() { return repoName; }
    public void setRepoName(String repoName) { this.repoName = repoName; }

    public String getBaseBranch() { return baseBranch; }
    public void setBaseBranch(String baseBranch) { this.baseBranch = baseBranch; }

    public String getWorkingBranch() { return workingBranch; }
    public void setWorkingBranch(String workingBranch) { this.workingBranch = workingBranch; }

    public String getWorkspacePath() { return workspacePath; }
    public void setWorkspacePath(String workspacePath) { this.workspacePath = workspacePath; }

    public Integer getIssueId() { return issueId; }
    public void setIssueId(Integer issueId) { this.issueId = issueId; }

    public String getIssueTitle() { return issueTitle; }
    public void setIssueTitle(String issueTitle) { this.issueTitle = issueTitle; }

    public String getIssueBody() { return issueBody; }
    public void setIssueBody(String issueBody) { this.issueBody = issueBody; }

    public String getUserPrompt() { return userPrompt; }
    public void setUserPrompt(String userPrompt) { this.userPrompt = userPrompt; }

    public List<String> getRepoFileTree() { return repoFileTree; }
    public void setRepoFileTree(List<String> repoFileTree) { this.repoFileTree = Models.mutable(repoFileTree); }

    public List<String> getRelevantFiles() { return relevantFiles; }
    public void setRelevantFiles(List<String> relevantFiles) { this.relevantFiles = Models.mutable(relevantFiles); }

    public ExecutionPlan getPlan() { return plan; }
    public void setPlan(ExecutionPlan plan) { this.plan = plan; }

    public CodeAnalysis getAnalysis() { return analysis; }
    public void setAnalysis(CodeAnalysis analysis) { this.analysis = analysis; }

    public List<FilePatch> getModifiedPatches() { return modifiedPatches; }
    public void setModifiedPatches(List<FilePatch> modifiedPatches) {
        this.modifiedPatches = Models.mutable(modifiedPatches);
    }

    public String getGitDiff() { return gitDiff; }
    public void setGitDiff(String gitDiff) { this.gitDiff = gitDiff == null ? "" : gitDiff; }

    public List<TestResult> getTestResults() { return testResults; }
    public void setTestResults(List<TestResult> testResults) { this.testResults = Models.mutable(testResults); }

    public int getDebugAttempts() { return debugAttempts; }
    public void setDebugAttempts(int debugAttempts) { this.debugAttempts = debugAttempts; }

    public int getMaxDebugAttempts() { return maxDebugAttempts; }
    public void setMaxDebugAttempts(int maxDebugAttempts) { this.maxDebugAttempts = maxDebugAttempts; }

    public CodeReview getReview() { return review; }
    public void setReview(CodeReview review) { this.review = review; }

    public int getReviewAttempts() { return reviewAttempts; }
    public void setReviewAttempts(int reviewAttempts) { this.reviewAttempts = reviewAttempts; }

    public int getMaxReviewAttempts() { return maxReviewAttempts; }
    public void setMaxReviewAttempts(int maxReviewAttempts) { this.maxReviewAttempts = maxReviewAttempts; }

    public boolean isHumanApproved() { return humanApproved; }
    public void setHumanApproved(boolean humanApproved) { this.humanApproved = humanApproved; }

    public String getPrUrl() { return prUrl; }
    public void setPrUrl(String prUrl) { this.prUrl = prUrl; }

    public Integer getPrNumber() { return prNumber; }
    public void setPrNumber(Integer prNumber) { this.prNumber = prNumber; }

    public String getCurrentStep() { return currentStep; }
    public void setCurrentStep(String currentStep) { this.currentStep = currentStep; }

    public RunStatus getStatus() { return status; }
    public void setStatus(RunStatus status) { this.status = status; }

    public List<AgentLogEntry> getLogs() { return logs; }
    public void setLogs(List<AgentLogEntry> logs) { this.logs = Models.mutable(logs); }

    public String getError() { return error; }
    public void setError(String error) { this.error = error; }

    public LlmMode getLlmMode() { return llmMode; }
    public void setLlmMode(LlmMode llmMode) { this.llmMode = llmMode; }

    public boolean isDemoWorkspace() { return demoWorkspace; }
    public void setDemoWorkspace(boolean demoWorkspace) { this.demoWorkspace = demoWorkspace; }

    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }

    public String getGithubToken() { return githubToken; }
    public void setGithubToken(String githubToken) { this.githubToken = githubToken; }
}
