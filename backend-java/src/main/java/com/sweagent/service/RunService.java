package com.sweagent.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sweagent.config.AgentProperties;
import com.sweagent.domain.AgentState;
import com.sweagent.domain.Enums.AgentMode;
import com.sweagent.domain.Enums.LlmMode;
import com.sweagent.domain.Enums.LogLevel;
import com.sweagent.domain.Enums.RunStatus;
import com.sweagent.domain.Models.AgentLogEntry;
import com.sweagent.domain.Models.CodeAnalysis;
import com.sweagent.domain.Models.CodeReview;
import com.sweagent.domain.Models.ExecutionPlan;
import com.sweagent.domain.Models.TestResult;
import com.sweagent.graph.SweGraph;
import com.sweagent.llm.LlmClient;
import com.sweagent.persistence.AgentCheckpointEntity;
import com.sweagent.persistence.AgentRunEntity;
import com.sweagent.persistence.AgentRunRepository;
import com.sweagent.persistence.CheckpointRepository;
import com.sweagent.persistence.UserEntity;
import com.sweagent.persistence.UserRepository;
import com.sweagent.tools.FileTools;
import com.sweagent.tools.GitTools;
import com.sweagent.tools.SandboxRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;

/** Run lifecycle: create, execute, checkpoint, approve, reject. */
@Service
public class RunService {

    private static final Logger log = LoggerFactory.getLogger(RunService.class);

    private final AgentRunRepository runRepository;
    private final CheckpointRepository checkpointRepository;
    private final UserRepository userRepository;
    private final SweGraph graph;
    private final LlmClient llmClient;
    private final SandboxRunner sandboxRunner;
    private final GitTools gitTools;
    private final FileTools fileTools;
    private final EventBus eventBus;
    private final AgentProperties properties;
    private final ObjectMapper objectMapper;
    private final ExecutorService executor;

    /** Caps simultaneous runs so parallel work cannot multiply quota use. */
    private final Semaphore runSlots;

    /** Run ids a person has asked to stop; checked between graph nodes. */
    private final Set<String> cancelled = ConcurrentHashMap.newKeySet();

    public RunService(AgentRunRepository runRepository, CheckpointRepository checkpointRepository,
                      UserRepository userRepository,
                      SweGraph graph, LlmClient llmClient, SandboxRunner sandboxRunner,
                      GitTools gitTools, FileTools fileTools, EventBus eventBus,
                      AgentProperties properties, ObjectMapper objectMapper,
                      ExecutorService agentExecutor) {
        this.runRepository = runRepository;
        this.checkpointRepository = checkpointRepository;
        this.userRepository = userRepository;
        this.graph = graph;
        this.llmClient = llmClient;
        this.sandboxRunner = sandboxRunner;
        this.gitTools = gitTools;
        this.fileTools = fileTools;
        this.eventBus = eventBus;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.executor = agentExecutor;
        this.runSlots = new Semaphore(Math.max(1, properties.getAgent().getMaxConcurrentRuns()));
    }

    // ------------------------------------------------------------------ create

    /**
     * Who a run belongs to, and the credential it may act with.
     *
     * @param userId      the signed-in user, or null when nobody is signed in
     * @param githubToken that user's own GitHub token, or null to fall back to
     *                    the server-wide one
     */
    public record RunOwner(String userId, String githubToken) {
        /** Local development, where no sign-in takes place. */
        public static RunOwner anonymous() {
            return new RunOwner(null, null);
        }
    }

    @Transactional
    public AgentRunEntity createRun(String repoName, String issueTitle, String issueBody,
                                    Integer issueId, AgentMode mode, String userPrompt,
                                    String repoUrl, String baseBranch) {
        return createRun(repoName, issueTitle, issueBody, issueId, mode, userPrompt,
                repoUrl, baseBranch, RunOwner.anonymous());
    }

    @Transactional
    public AgentRunEntity createRun(String repoName, String issueTitle, String issueBody,
                                    Integer issueId, AgentMode mode, String userPrompt,
                                    String repoUrl, String baseBranch, RunOwner owner) {
        String runId = "run_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        Path workspace = Path.of(properties.getWorkspaceRoot()).toAbsolutePath()
                .normalize().resolve(runId);

        String workingBranch = "fix/swe-" + runId;
        String resolvedBase = baseBranch == null || baseBranch.isBlank() ? "main" : baseBranch;

        String resolvedUrl = repoUrl;
        if ((resolvedUrl == null || resolvedUrl.isBlank()) && repoName != null && repoName.contains("/")) {
            resolvedUrl = "https://github.com/" + repoName + ".git";
        }

        try {
            Files.createDirectories(workspace);
        } catch (Exception e) {
            throw new IllegalStateException("Could not create workspace for " + runId, e);
        }

        // Clone with the starter's own credential where there is one, so a private
        // repository is only reachable if THEY were granted access to it.
        String effectiveToken = owner.githubToken() != null && !owner.githubToken().isBlank()
                ? owner.githubToken()
                : properties.getGithub().getToken();

        // Work on the repository the user actually chose. Seeding every run from
        // the bundled sample would mean the agent analyses demo code while the UI
        // claims it is working on their project.
        String workspaceSource;
        boolean cloned = false;
        if (isDemoRepo(repoName) || resolvedUrl == null || resolvedUrl.isBlank()) {
            workspaceSource = seedFromSample(workspace, runId);
        } else {
            cloned = gitTools.cloneRepo(workspace, resolvedUrl, resolvedBase, effectiveToken);
            if (cloned) {
                workspaceSource = "cloned " + resolvedUrl + " @ " + resolvedBase;
            } else {
                // Never silently substitute the demo repo for the real one.
                workspaceSource = "CLONE FAILED for " + resolvedUrl
                        + " - falling back to the bundled sample repository. The agent is NOT "
                        + "analysing your project. Check the URL, branch, and whether a token "
                        + "is needed for a private repository.";
                log.error(workspaceSource);
                seedFromSample(workspace, runId);
            }
        }

        // A clone already carries history; a sample-seeded workspace needs one so
        // diffs, commits and the eventual push operate on a real branch.
        boolean gitReady = cloned || gitTools.initRepo(workspace, resolvedBase);
        if (gitReady) {
            gitTools.createBranch(workspace, workingBranch);
        }

        AgentRunEntity entity = new AgentRunEntity();
        entity.setId(runId);
        entity.setUserId(owner.userId());
        entity.setRepoName(repoName);
        entity.setRepoUrl(resolvedUrl);
        entity.setMode(mode.value());
        entity.setStatus(RunStatus.PENDING.value());
        entity.setCurrentStep("pending");
        entity.setIssueId(issueId);
        entity.setIssueTitle(issueTitle);
        entity.setIssueBody(issueBody == null ? "" : issueBody);
        entity.setUserPrompt(userPrompt);
        entity.setBaseBranch(resolvedBase);
        entity.setWorkingBranch(workingBranch);
        entity.setWorkspacePath(workspace.toString());
        entity.setLlmMode(llmClient.mode().value());
        entity.setSandboxMode(sandboxRunner.effectiveMode().value());

        String note = "Workspace for %s (run %s): %s. Reasoning: %s; sandbox: %s.%s"
                .formatted(repoName, runId, workspaceSource, llmClient.mode().value(),
                        sandboxRunner.effectiveMode().value(),
                        gitReady ? "" : " WARNING: git unavailable, no branch created.");

        boolean healthy = llmClient.mode() == LlmMode.LIVE && gitReady
                && (cloned || isDemoRepo(repoName));
        entity.setLogsJson(writeJson(List.of(
                AgentLogEntry.of("System", note,
                        healthy ? LogLevel.INFO : LogLevel.WARNING).toMap())));

        return runRepository.save(entity);
    }

    /** The bundled demo repository, which legitimately seeds from the sample. */
    private boolean isDemoRepo(String repoName) {
        return repoName == null || repoName.isBlank()
                || repoName.contains("demo-project") || repoName.contains("demo-org");
    }

    private String seedFromSample(Path workspace, String runId) {
        Path seed = Path.of(properties.getSampleRepoPath()).toAbsolutePath().normalize();
        if (!Files.isDirectory(seed)) {
            log.warn("Sample repository {} not found; starting from an empty workspace.", seed);
            return "empty workspace (sample repository not found)";
        }
        try {
            fileTools.copyTree(seed, workspace);
            return "seeded from the bundled sample repository";
        } catch (Exception e) {
            throw new IllegalStateException("Could not seed workspace for " + runId, e);
        }
    }

    // ----------------------------------------------------------------- execute

    /**
     * Kick off the graph on a virtual thread; the HTTP request returns at once.
     *
     * <p>Only {@code swe.agent.max-concurrent-runs} execute simultaneously.
     * Others wait their turn and are marked {@code queued}, so a double-clicked
     * button costs one run's worth of quota rather than two.
     */
    public void executeAsync(String runId) {
        markQueued(runId);

        executor.submit(() -> {
            try {
                // Blocks until a slot frees up. The run is already recorded as
                // queued, so the UI can show why nothing is happening yet.
                runSlots.acquire();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                markFailed(runId, "Interrupted while waiting for an execution slot.");
                return;
            }

            try {
                if (cancelled.contains(runId)) {
                    log.info("Run {} was cancelled before it started", runId);
                    markCancelled(runId);
                    return;
                }
                execute(runId);
            } catch (RunCancelledException e) {
                log.info("Run {} cancelled: {}", runId, e.getMessage());
                markCancelled(runId);
                eventBus.publish(runId, "run_cancelled", Map.of("reason", "cancelled by user"));
            } catch (Exception e) {
                log.error("Run {} failed: {}", runId, e.getMessage(), e);
                markFailed(runId, e.getMessage());
                eventBus.publish(runId, "run_failed", Map.of("error", String.valueOf(e.getMessage())));
            } finally {
                cancelled.remove(runId);
                runSlots.release();
            }
        });
    }

    /** Thrown from inside the graph when a person asks to stop. */
    public static class RunCancelledException extends RuntimeException {
        public RunCancelledException(String message) {
            super(message);
        }
    }

    /**
     * Ask a run to stop.
     *
     * <p>Cooperative: the graph checks between nodes rather than killing a
     * thread mid-write, so a workspace is never left half-patched.
     */
    @Transactional
    public boolean requestCancel(String runId) {
        AgentRunEntity entity = runRepository.findById(runId).orElse(null);
        if (entity == null) {
            return false;
        }
        RunStatus status = RunStatus.from(entity.getStatus());
        if (status == RunStatus.COMPLETED || status == RunStatus.FAILED
                || status == RunStatus.CANCELLED || status == RunStatus.REJECTED) {
            return false;
        }

        cancelled.add(runId);
        log.info("Cancellation requested for run {}", runId);
        eventBus.publish(runId, "cancel_requested", Map.of("run_id", runId));
        return true;
    }

    public boolean isCancelRequested(String runId) {
        return cancelled.contains(runId);
    }

    @Transactional
    public void markQueued(String runId) {
        runRepository.findById(runId).ifPresent(entity -> {
            entity.setStatus(RunStatus.QUEUED.value());
            entity.setCurrentStep("queued");
            runRepository.save(entity);
        });
    }

    @Transactional
    public void markCancelled(String runId) {
        runRepository.findById(runId).ifPresent(entity -> {
            entity.setStatus(RunStatus.CANCELLED.value());
            entity.setCurrentStep("cancelled");
            List<Map<String, Object>> logs = new ArrayList<>(readLogs(entity));
            logs.add(AgentLogEntry.of("System",
                    "Run cancelled. Any changes already made remain in the workspace but "
                            + "were not pushed anywhere.", LogLevel.WARNING).toMap());
            entity.setLogsJson(writeJson(logs));
            runRepository.save(entity);
        });
    }

    public void execute(String runId) {
        AgentRunEntity entity = runRepository.findById(runId)
                .orElseThrow(() -> new IllegalArgumentException("Run not found: " + runId));

        entity.setStatus(RunStatus.RUNNING.value());
        entity.setLlmMode(llmClient.mode().value());
        entity.setSandboxMode(sandboxRunner.effectiveMode().value());
        runRepository.save(entity);

        eventBus.publish(runId, "run_started", Map.of(
                "status", "running",
                "llm_mode", llmClient.mode().value(),
                "sandbox_mode", sandboxRunner.effectiveMode().value()));

        AgentState state = buildInitialState(entity);
        AtomicInteger sequence = new AtomicInteger();

        AgentState finalState = graph.execute(state, event -> {
            int step = sequence.incrementAndGet();
            persistState(runId, event.node().nodeName(), event.state(), step);
            eventBus.publish(runId, "step_completed", Map.of(
                    "step", event.node().nodeName(),
                    "current_step", event.state().getCurrentStep(),
                    "status", event.state().getStatus().value(),
                    "logs", tailLogs(event.state(), 3),
                    "git_diff", event.state().getGitDiff(),
                    "test_results", serialiseTestResults(event.state().getTestResults())));
        }, () -> cancelled.contains(runId));

        if (finalState.getStatus() == RunStatus.AWAITING_APPROVAL && !finalState.isHumanApproved()) {
            eventBus.publish(runId, "awaiting_approval", Map.of(
                    "review", finalState.getReview() == null ? Map.of()
                            : objectMapper.convertValue(finalState.getReview(), Map.class),
                    "git_diff", finalState.getGitDiff()));
        } else {
            eventBus.publish(runId, "run_completed", mapOfNullable(
                    "status", finalState.getStatus().value(),
                    "pr_url", finalState.getPrUrl(),
                    "pr_number", finalState.getPrNumber()));
        }
    }

    // ----------------------------------------------------------------- approve

    /**
     * Human signoff: resume the graph and open a real pull request.
     *
     * <p>Records whatever actually happened, including failure -- never a
     * hardcoded success.
     */
    public AgentRunEntity approve(String runId) {
        AgentRunEntity entity = runRepository.findById(runId)
                .orElseThrow(() -> new IllegalArgumentException("Run not found: " + runId));

        String status = entity.getStatus();
        if (!RunStatus.AWAITING_APPROVAL.value().equals(status)
                && !RunStatus.RUNNING.value().equals(status)) {
            throw new IllegalStateException(
                    "Run %s is '%s' and is not awaiting approval".formatted(runId, status));
        }

        entity.setHumanApproved(true);
        runRepository.save(entity);

        AgentState state = restoreState(entity);
        state.setHumanApproved(true);
        state.log("Human Gate", "Human approved the changes. Creating the pull request.",
                LogLevel.SUCCESS);

        AgentState finalState = graph.createPullRequest(state);
        persistState(runId, "create_pr", finalState, 999);

        AgentRunEntity updated = runRepository.findById(runId).orElseThrow();
        eventBus.publish(runId, "run_approved", mapOfNullable(
                "status", updated.getStatus(),
                "pr_url", updated.getPrUrl(),
                "pr_number", updated.getPrNumber(),
                "error", updated.getError()));
        return updated;
    }

    @Transactional
    public AgentRunEntity reject(String runId, String reason) {
        AgentRunEntity entity = runRepository.findById(runId)
                .orElseThrow(() -> new IllegalArgumentException("Run not found: " + runId));

        entity.setStatus(RunStatus.REJECTED.value());
        entity.setHumanApproved(false);
        entity.setCurrentStep("rejected");

        List<Map<String, Object>> logs = new ArrayList<>(readLogs(entity));
        logs.add(AgentLogEntry.of("Human Gate",
                ("Human rejected the changes. " + (reason == null ? "" : reason)).strip(),
                LogLevel.WARNING).toMap());
        entity.setLogsJson(writeJson(logs));

        AgentRunEntity saved = runRepository.save(entity);
        eventBus.publish(runId, "run_rejected", Map.of("reason", reason == null ? "" : reason));
        return saved;
    }

    // ------------------------------------------------------------------ reads

    @Transactional(readOnly = true)
    public List<AgentRunEntity> listRuns(int limit, int offset) {
        return listRuns(null, limit, offset);
    }

    /**
     * List runs, scoped to one user when there is one.
     *
     * <p>A null {@code userId} means nobody is signed in, which only happens in
     * single-user local development -- there everything is the operator's own, so
     * returning all runs is correct. Once someone IS signed in they must see only
     * their own, or every user reads everyone else's repositories and diffs.
     */
    @Transactional(readOnly = true)
    public List<AgentRunEntity> listRuns(String userId, int limit, int offset) {
        PageRequest page = PageRequest.of(offset / Math.max(1, limit), limit);

        if (userId == null) {
            // Nobody is signed in. If signing in is possible at all, that is a
            // deliberate state and must show nothing -- otherwise logging out
            // reveals MORE than staying logged in, which is plainly wrong.
            return signInAvailable() ? List.of() : runRepository.findAllByOrderByCreatedAtDesc(page);
        }

        return includeUnownedRuns()
                ? runRepository.findOwnedOrUnowned(userId, page)
                : runRepository.findByUserIdOrderByCreatedAtDesc(userId, page);
    }

    /** True when a GitHub OAuth app is configured, so signing in is possible. */
    private boolean signInAvailable() {
        var auth = properties.getAuth();
        return auth.getGithubClientId() != null && !auth.getGithubClientId().isBlank()
                && auth.getGithubClientSecret() != null && !auth.getGithubClientSecret().isBlank();
    }

    /**
     * Whether runs with no owner should be visible to a signed-in user.
     *
     * <p>True only while sign-in is optional, which means a single-user local
     * install: unowned rows there are runs made before login existed, and they
     * are the operator's own. Once sign-in is enforced the deployment is shared,
     * and mixing unowned runs into someone's list would leak another person's
     * work.
     */
    private boolean includeUnownedRuns() {
        return !properties.getAuth().isRequired();
    }

    @Transactional(readOnly = true)
    public Optional<AgentRunEntity> findRun(String runId) {
        return runRepository.findById(runId);
    }

    /**
     * Find a run the given user is allowed to see.
     *
     * <p>Returns empty rather than throwing "forbidden" for someone else's run:
     * a distinct error would confirm that the run id exists, which is itself a
     * small leak.
     */
    @Transactional(readOnly = true)
    public Optional<AgentRunEntity> findRunFor(String runId, String userId) {
        return runRepository.findById(runId).filter(run -> canAccess(run, userId));
    }

    /**
     * Whether this caller may see a given run.
     *
     * <p>Signed out: nothing, once signing in is possible. Signed in: your own
     * runs, plus ownerless legacy ones while sign-in is still optional.
     */
    public boolean canAccess(AgentRunEntity run, String userId) {
        if (userId == null) {
            return !signInAvailable();
        }
        if (userId.equals(run.getUserId())) {
            return true;
        }
        // Legacy runs from before sign-in existed, on a single-user install.
        return run.getUserId() == null && includeUnownedRuns();
    }

    // ------------------------------------------------------------- state <-> db

    AgentState buildInitialState(AgentRunEntity entity) {
        AgentState state = new AgentState();
        state.setRunId(entity.getId());
        state.setMode(AgentMode.from(entity.getMode()));
        state.setRepoUrl(entity.getRepoUrl() == null ? "" : entity.getRepoUrl());
        state.setRepoName(entity.getRepoName() == null ? "unknown-repo" : entity.getRepoName());
        state.setBaseBranch(entity.getBaseBranch());
        state.setWorkingBranch(entity.getWorkingBranch());
        state.setWorkspacePath(entity.getWorkspacePath());
        state.setIssueId(entity.getIssueId());
        state.setIssueTitle(entity.getIssueTitle());
        state.setIssueBody(entity.getIssueBody() == null ? "" : entity.getIssueBody());
        state.setUserPrompt(entity.getUserPrompt());
        state.setRepoFileTree(fileTools.listFilesRecursive(entity.getWorkspacePath()));
        state.setMaxDebugAttempts(properties.getAgent().getMaxDebugAttempts());
        state.setMaxReviewAttempts(properties.getAgent().getMaxReviewAttempts());
        state.setStatus(RunStatus.RUNNING);
        state.setCurrentStep("planner");
        state.setLlmMode(llmClient.mode());
        // Scripted walkthrough fixtures edit specific files in the sample repo;
        // they must never be served for a real cloned project.
        state.setDemoWorkspace(isDemoRepo(entity.getRepoName()));
        state.setUserId(entity.getUserId());

        // Look the token up from the user record rather than storing a copy on
        // the run: a credential duplicated across rows is one more place it can
        // leak, and it would go stale when the user re-authorises.
        if (entity.getUserId() != null) {
            userRepository.findById(entity.getUserId())
                    .map(UserEntity::getGithubAccessToken)
                    .filter(token -> token != null && !token.isBlank())
                    .ifPresent(state::setGithubToken);
        }

        state.setLogs(readLogEntries(entity));
        return state;
    }

    /** Rebuild state from persisted columns so approval can resume the graph. */
    AgentState restoreState(AgentRunEntity entity) {
        AgentState state = buildInitialState(entity);
        state.setPlan(readJson(entity.getPlanJson(), ExecutionPlan.class));
        state.setAnalysis(readJson(entity.getAnalysisJson(), CodeAnalysis.class));
        state.setReview(readJson(entity.getReviewJson(), CodeReview.class));
        state.setGitDiff(entity.getGitDiff() == null ? "" : entity.getGitDiff());
        state.setDebugAttempts(entity.getDebugAttempts());
        state.setReviewAttempts(entity.getReviewAttempts());
        state.setStatus(RunStatus.from(entity.getStatus()));
        state.setCurrentStep(entity.getCurrentStep());

        try {
            List<TestResult> results = objectMapper.readValue(
                    entity.getTestResultsJson() == null ? "[]" : entity.getTestResultsJson(),
                    new TypeReference<List<TestResult>>() {
                    });
            state.setTestResults(results);
        } catch (Exception e) {
            log.warn("Could not restore test results for {}: {}", entity.getId(), e.getMessage());
        }
        return state;
    }

    @Transactional
    public void persistState(String runId, String nodeName, AgentState state, int sequence) {
        AgentRunEntity entity = runRepository.findById(runId).orElse(null);
        if (entity == null) {
            return;
        }

        entity.setCurrentStep(state.getCurrentStep());
        entity.setStatus(state.getStatus().value());
        if (state.getPlan() != null) {
            entity.setPlanJson(writeJson(state.getPlan()));
        }
        if (state.getAnalysis() != null) {
            entity.setAnalysisJson(writeJson(state.getAnalysis()));
        }
        if (state.getReview() != null) {
            entity.setReviewJson(writeJson(state.getReview()));
        }
        entity.setGitDiff(state.getGitDiff());
        entity.setTestResultsJson(writeJson(state.getTestResults()));
        entity.setDebugAttempts(state.getDebugAttempts());
        entity.setReviewAttempts(state.getReviewAttempts());
        entity.setPrUrl(state.getPrUrl());
        entity.setPrNumber(state.getPrNumber());
        entity.setError(state.getError());
        entity.setLlmMode(state.getLlmMode().value());
        entity.setHumanApproved(state.isHumanApproved());
        entity.setLogsJson(writeJson(state.getLogs().stream().map(AgentLogEntry::toMap).toList()));
        runRepository.save(entity);

        AgentCheckpointEntity checkpoint = new AgentCheckpointEntity();
        checkpoint.setRunId(runId);
        checkpoint.setNodeName(nodeName);
        checkpoint.setSequence(sequence);
        checkpoint.setStateJson(writeJson(snapshot(state)));
        checkpointRepository.save(checkpoint);
    }

    @Transactional
    public void markFailed(String runId, String error) {
        runRepository.findById(runId).ifPresent(entity -> {
            entity.setStatus(RunStatus.FAILED.value());
            entity.setError(error);
            List<Map<String, Object>> logs = new ArrayList<>(readLogs(entity));
            logs.add(AgentLogEntry.of("System", "Run execution error: " + error,
                    LogLevel.ERROR).toMap());
            entity.setLogsJson(writeJson(logs));
            runRepository.save(entity);
        });
    }

    // ----------------------------------------------------------------- helpers

    private Map<String, Object> snapshot(AgentState state) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("run_id", state.getRunId());
        map.put("current_step", state.getCurrentStep());
        map.put("status", state.getStatus().value());
        map.put("debug_attempts", state.getDebugAttempts());
        map.put("review_attempts", state.getReviewAttempts());
        map.put("relevant_files", state.getRelevantFiles());
        map.put("git_diff", state.getGitDiff());
        map.put("human_approved", state.isHumanApproved());
        map.put("llm_mode", state.getLlmMode().value());
        map.put("timestamp", Instant.now().toString());
        return map;
    }

    private List<Map<String, Object>> tailLogs(AgentState state, int count) {
        List<AgentLogEntry> logs = state.getLogs();
        return logs.subList(Math.max(0, logs.size() - count), logs.size())
                .stream().map(AgentLogEntry::toMap).toList();
    }

    private List<Map<String, Object>> serialiseTestResults(List<TestResult> results) {
        return results.stream()
                .map(result -> (Map<String, Object>) objectMapper.convertValue(result, Map.class))
                .toList();
    }

    private List<AgentLogEntry> readLogEntries(AgentRunEntity entity) {
        try {
            return objectMapper.readValue(
                    entity.getLogsJson() == null ? "[]" : entity.getLogsJson(),
                    new TypeReference<List<AgentLogEntry>>() {
                    });
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    private List<Map<String, Object>> readLogs(AgentRunEntity entity) {
        try {
            return objectMapper.readValue(
                    entity.getLogsJson() == null ? "[]" : entity.getLogsJson(),
                    new TypeReference<List<Map<String, Object>>>() {
                    });
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            log.warn("Could not serialise {}: {}", value.getClass().getSimpleName(), e.getMessage());
            return null;
        }
    }

    private <T> T readJson(String json, Class<T> type) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, type);
        } catch (Exception e) {
            log.warn("Could not deserialise {}: {}", type.getSimpleName(), e.getMessage());
            return null;
        }
    }

    /** Map.of rejects null values; run results legitimately contain them. */
    private static Map<String, Object> mapOfNullable(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return map;
    }
}
