package com.sweagent.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * A single autonomous run.
 *
 * <p>Structured agent output is stored as JSON text rather than normalised
 * columns: the schemas evolve with the prompts, and the frontend consumes them
 * verbatim. Column names match the Python backend's table exactly, so either
 * implementation can read the same database.
 */
@Entity
@Table(name = "agent_runs")
public class AgentRunEntity {

    @Id
    @Column(name = "id", nullable = false, length = 64)
    private String id;

    @Column(name = "repository_id", length = 64)
    private String repositoryId;

    /** Who started this run. Null for runs created before sign-in existed. */
    @Column(name = "user_id", length = 64)
    private String userId;

    @Column(name = "repo_name")
    private String repoName;

    @Column(name = "repo_url", length = 1024)
    private String repoUrl;

    @Column(name = "mode", nullable = false, length = 32)
    private String mode = "issue_resolution";

    @Column(name = "status", nullable = false, length = 32)
    private String status = "pending";

    @Column(name = "current_step", nullable = false, length = 64)
    private String currentStep = "pending";

    @Column(name = "issue_id")
    private Integer issueId;

    @Column(name = "issue_title", nullable = false, length = 1024)
    private String issueTitle;

    @Column(name = "issue_body")
    private String issueBody = "";

    @Column(name = "user_prompt")
    private String userPrompt;

    @Column(name = "base_branch", nullable = false, length = 255)
    private String baseBranch = "main";

    @Column(name = "working_branch", nullable = false, length = 255)
    private String workingBranch = "";

    @Column(name = "workspace_path", nullable = false, length = 1024)
    private String workspacePath;

    @Column(name = "plan_json")
    private String planJson;

    @Column(name = "analysis_json")
    private String analysisJson;

    @Column(name = "git_diff")
    private String gitDiff = "";

    @Column(name = "test_results_json")
    private String testResultsJson = "[]";

    @Column(name = "review_json")
    private String reviewJson;

    @Column(name = "debug_attempts", nullable = false)
    private int debugAttempts;

    @Column(name = "review_attempts", nullable = false)
    private int reviewAttempts;

    @Column(name = "human_approved", nullable = false)
    private boolean humanApproved;

    @Column(name = "pr_url", length = 1024)
    private String prUrl;

    @Column(name = "pr_number")
    private Integer prNumber;

    /** Observability: was this run real inference, or scripted fallback? */
    @Column(name = "llm_mode", nullable = false, length = 16)
    private String llmMode = "mock";

    @Column(name = "sandbox_mode", nullable = false, length = 16)
    private String sandboxMode = "local";

    @Column(name = "error")
    private String error;

    @Column(name = "logs_json")
    private String logsJson = "[]";

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    // --- accessors -----------------------------------------------------------

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getRepositoryId() { return repositoryId; }
    public void setRepositoryId(String repositoryId) { this.repositoryId = repositoryId; }

    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }

    public String getRepoName() { return repoName; }
    public void setRepoName(String repoName) { this.repoName = repoName; }

    public String getRepoUrl() { return repoUrl; }
    public void setRepoUrl(String repoUrl) { this.repoUrl = repoUrl; }

    public String getMode() { return mode; }
    public void setMode(String mode) { this.mode = mode; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getCurrentStep() { return currentStep; }
    public void setCurrentStep(String currentStep) { this.currentStep = currentStep; }

    public Integer getIssueId() { return issueId; }
    public void setIssueId(Integer issueId) { this.issueId = issueId; }

    public String getIssueTitle() { return issueTitle; }
    public void setIssueTitle(String issueTitle) { this.issueTitle = issueTitle; }

    public String getIssueBody() { return issueBody; }
    public void setIssueBody(String issueBody) { this.issueBody = issueBody; }

    public String getUserPrompt() { return userPrompt; }
    public void setUserPrompt(String userPrompt) { this.userPrompt = userPrompt; }

    public String getBaseBranch() { return baseBranch; }
    public void setBaseBranch(String baseBranch) { this.baseBranch = baseBranch; }

    public String getWorkingBranch() { return workingBranch; }
    public void setWorkingBranch(String workingBranch) { this.workingBranch = workingBranch; }

    public String getWorkspacePath() { return workspacePath; }
    public void setWorkspacePath(String workspacePath) { this.workspacePath = workspacePath; }

    public String getPlanJson() { return planJson; }
    public void setPlanJson(String planJson) { this.planJson = planJson; }

    public String getAnalysisJson() { return analysisJson; }
    public void setAnalysisJson(String analysisJson) { this.analysisJson = analysisJson; }

    public String getGitDiff() { return gitDiff; }
    public void setGitDiff(String gitDiff) { this.gitDiff = gitDiff; }

    public String getTestResultsJson() { return testResultsJson; }
    public void setTestResultsJson(String testResultsJson) { this.testResultsJson = testResultsJson; }

    public String getReviewJson() { return reviewJson; }
    public void setReviewJson(String reviewJson) { this.reviewJson = reviewJson; }

    public int getDebugAttempts() { return debugAttempts; }
    public void setDebugAttempts(int debugAttempts) { this.debugAttempts = debugAttempts; }

    public int getReviewAttempts() { return reviewAttempts; }
    public void setReviewAttempts(int reviewAttempts) { this.reviewAttempts = reviewAttempts; }

    public boolean isHumanApproved() { return humanApproved; }
    public void setHumanApproved(boolean humanApproved) { this.humanApproved = humanApproved; }

    public String getPrUrl() { return prUrl; }
    public void setPrUrl(String prUrl) { this.prUrl = prUrl; }

    public Integer getPrNumber() { return prNumber; }
    public void setPrNumber(Integer prNumber) { this.prNumber = prNumber; }

    public String getLlmMode() { return llmMode; }
    public void setLlmMode(String llmMode) { this.llmMode = llmMode; }

    public String getSandboxMode() { return sandboxMode; }
    public void setSandboxMode(String sandboxMode) { this.sandboxMode = sandboxMode; }

    public String getError() { return error; }
    public void setError(String error) { this.error = error; }

    public String getLogsJson() { return logsJson; }
    public void setLogsJson(String logsJson) { this.logsJson = logsJson; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
