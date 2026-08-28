package com.sweagent.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.sweagent.domain.Enums.AgentMode;
import jakarta.validation.constraints.NotBlank;

import java.time.Instant;
import java.util.List;

/** Request and response contracts. Field names match the Python backend's JSON exactly. */
public final class Dtos {

    private Dtos() {
    }

    public record CreateRunRequest(
            @NotBlank String repoName,
            @NotBlank String issueTitle,
            String issueBody,
            Integer issueId,
            AgentMode mode,
            String userPrompt,
            String repoUrl,
            String baseBranch
    ) {
        public CreateRunRequest {
            issueBody = issueBody == null ? "" : issueBody;
            mode = mode == null ? AgentMode.ISSUE_RESOLUTION : mode;
            baseBranch = baseBranch == null || baseBranch.isBlank() ? "main" : baseBranch;
        }
    }

    public record RejectRunRequest(String reason) {
        public RejectRunRequest {
            reason = reason == null ? "" : reason;
        }
    }

    /**
     * Nested agent output is exposed as raw {@link JsonNode} so the stored JSON
     * reaches the frontend byte-for-byte, exactly as the Python backend's
     * {@code *_json} columns do.
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record AgentRunResponse(
            String id,
            String repositoryId,
            String repoName,
            String repoUrl,
            String mode,
            String status,
            String currentStep,

            Integer issueId,
            String issueTitle,
            String issueBody,
            String userPrompt,

            String baseBranch,
            String workingBranch,
            String workspacePath,

            JsonNode planJson,
            JsonNode analysisJson,
            String gitDiff,
            JsonNode testResultsJson,
            JsonNode reviewJson,

            int debugAttempts,
            int reviewAttempts,
            boolean humanApproved,
            String prUrl,
            Integer prNumber,

            String llmMode,
            String sandboxMode,
            String error,

            JsonNode logsJson,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record ApprovalResponse(String status, String prUrl, Integer prNumber, String error) {
    }

    public record RepositoryResponse(
            String id,
            String name,
            String owner,
            String fullName,
            String url,
            String cloneUrl,
            String defaultBranch,
            String language,
            boolean simulated
    ) {
    }

    public record ConnectRepoRequest(@NotBlank String owner, @NotBlank String name) {
    }

    /**
     * Operating-mode report. Every fallback the system is running on is named
     * here and echoed as a human-readable warning, so a demo can never be
     * mistaken for the real thing.
     */
    public record SettingsResponse(
            String llmMode,
            String geminiModel,
            boolean hasGeminiKey,
            long mockCallCount,
            long liveCallCount,

            String sandboxMode,
            String effectiveSandboxMode,
            boolean dockerAvailable,

            String githubMode,
            boolean hasGithubToken,
            boolean gitAvailable,
            String eventBusBackend,
            String parserBackend,
            String retrievalBackend,
            String authMode,
            long retryCount,

            List<String> availableModels,
            List<String> warnings
    ) {
    }

    public record RootResponse(
            String service,
            String status,
            String implementation,
            String llmMode,
            String sandboxMode,
            String githubMode,
            String eventBus,
            String docs
    ) {
    }
}
