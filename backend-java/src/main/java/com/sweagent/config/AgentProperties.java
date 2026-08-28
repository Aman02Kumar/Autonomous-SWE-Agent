package com.sweagent.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * Typed configuration, bound from application.yml and overridable by the same
 * environment variables the Python backend uses (GEMINI_API_KEY, SANDBOX_MODE,
 * GITHUB_TOKEN, ...) so a single .env drives either implementation.
 */
@ConfigurationProperties(prefix = "swe")
public class AgentProperties {

    private final Llm llm = new Llm();
    private final Github github = new Github();
    private final Git git = new Git();
    private final Sandbox sandbox = new Sandbox();
    private final Agent agent = new Agent();
    private final Auth auth = new Auth();
    private final Redis redis = new Redis();
    private final Search search = new Search();

    private String workspaceRoot = "./workspaces";
    private String sampleRepoPath = "../sample-target-repo";
    private List<String> corsOrigins = List.of("http://localhost:3000", "http://127.0.0.1:3000");

    public static class Llm {
        /** Empty means mock mode: agents return scripted placeholders, not reasoning. */
        private String apiKey = "";
        private String model = "gemini-2.5-flash";
        private String endpoint = "https://generativelanguage.googleapis.com/v1beta/models";
        private String embeddingModel = "gemini-embedding-001";
        private int timeoutSeconds = 120;
        /** Transient 503/429 responses are retried before any fixture fallback. */
        private int maxAttempts = 4;
        private double retryBaseSeconds = 2.0;
        private double retryMaxSeconds = 20.0;

        public String getApiKey() { return apiKey; }
        public void setApiKey(String apiKey) { this.apiKey = apiKey; }
        public String getModel() { return model; }
        public void setModel(String model) { this.model = model; }
        public String getEmbeddingModel() { return embeddingModel; }
        public void setEmbeddingModel(String embeddingModel) { this.embeddingModel = embeddingModel; }
        public int getMaxAttempts() { return maxAttempts; }
        public void setMaxAttempts(int maxAttempts) { this.maxAttempts = maxAttempts; }
        public double getRetryBaseSeconds() { return retryBaseSeconds; }
        public void setRetryBaseSeconds(double retryBaseSeconds) { this.retryBaseSeconds = retryBaseSeconds; }
        public double getRetryMaxSeconds() { return retryMaxSeconds; }
        public void setRetryMaxSeconds(double retryMaxSeconds) { this.retryMaxSeconds = retryMaxSeconds; }
        public String getEndpoint() { return endpoint; }
        public void setEndpoint(String endpoint) { this.endpoint = endpoint; }
        public int getTimeoutSeconds() { return timeoutSeconds; }
        public void setTimeoutSeconds(int timeoutSeconds) { this.timeoutSeconds = timeoutSeconds; }
    }

    public static class Github {
        /** Empty means pull requests are simulated, never created. */
        private String token = "";
        private String webhookSecret = "";
        private String defaultOwner = "unknown-owner";
        private String apiBase = "https://api.github.com";
        /**
         * Start a run automatically when a matching issue arrives by webhook.
         *
         * <p>Off by default: a webhook has no signed-in user, so any run it starts
         * spends this server's quota and pushes with its token. Anyone able to
         * file an issue could therefore trigger work on your behalf.
         */
        private boolean autoRunOnIssue = false;
        /** Only auto-run for issues carrying this label. Blank means any issue. */
        private String autoRunLabel = "swe-agent";

        public boolean isAutoRunOnIssue() { return autoRunOnIssue; }
        public void setAutoRunOnIssue(boolean autoRunOnIssue) { this.autoRunOnIssue = autoRunOnIssue; }
        public String getAutoRunLabel() { return autoRunLabel; }
        public void setAutoRunLabel(String autoRunLabel) { this.autoRunLabel = autoRunLabel; }

        public String getToken() { return token; }
        public void setToken(String token) { this.token = token; }
        public String getWebhookSecret() { return webhookSecret; }
        public void setWebhookSecret(String webhookSecret) { this.webhookSecret = webhookSecret; }
        public String getDefaultOwner() { return defaultOwner; }
        public void setDefaultOwner(String defaultOwner) { this.defaultOwner = defaultOwner; }
        public String getApiBase() { return apiBase; }
        public void setApiBase(String apiBase) { this.apiBase = apiBase; }
    }

    public static class Git {
        private String authorName = "Autonomous SWE Agent";
        private String authorEmail = "swe-agent@localhost";
        /** Hard caps so a credential prompt can never stall a run. */
        private int timeoutSeconds = 30;
        private int pushTimeoutSeconds = 60;
        /** Cloning a real repository takes longer than a local git command. */
        private int cloneTimeoutSeconds = 180;

        public int getCloneTimeoutSeconds() { return cloneTimeoutSeconds; }
        public void setCloneTimeoutSeconds(int cloneTimeoutSeconds) {
            this.cloneTimeoutSeconds = cloneTimeoutSeconds;
        }

        public String getAuthorName() { return authorName; }
        public void setAuthorName(String authorName) { this.authorName = authorName; }
        public String getAuthorEmail() { return authorEmail; }
        public void setAuthorEmail(String authorEmail) { this.authorEmail = authorEmail; }
        public int getTimeoutSeconds() { return timeoutSeconds; }
        public void setTimeoutSeconds(int timeoutSeconds) { this.timeoutSeconds = timeoutSeconds; }
        public int getPushTimeoutSeconds() { return pushTimeoutSeconds; }
        public void setPushTimeoutSeconds(int pushTimeoutSeconds) { this.pushTimeoutSeconds = pushTimeoutSeconds; }
    }

    public static class Sandbox {
        /** "docker" for an isolated container, "local" for a bare subprocess. */
        private String mode = "local";
        private String pythonImage = "python:3.11-slim";
        private String nodeImage = "node:20-slim";
        private int timeoutSeconds = 120;
        private String memoryLimit = "2g";
        private double cpuLimit = 2.0;
        /**
         * Allow sandbox containers to reach the network so npm/pip can install
         * dependencies. Set false for a fully isolated sandbox -- but then any
         * repository that does not vendor its dependencies will fail to run.
         */
        private boolean allowDependencyNetwork = true;

        public boolean isAllowDependencyNetwork() { return allowDependencyNetwork; }
        public void setAllowDependencyNetwork(boolean allowDependencyNetwork) {
            this.allowDependencyNetwork = allowDependencyNetwork;
        }

        public String getMode() { return mode; }
        public void setMode(String mode) { this.mode = mode; }
        public String getPythonImage() { return pythonImage; }
        public void setPythonImage(String pythonImage) { this.pythonImage = pythonImage; }
        public String getNodeImage() { return nodeImage; }
        public void setNodeImage(String nodeImage) { this.nodeImage = nodeImage; }
        public int getTimeoutSeconds() { return timeoutSeconds; }
        public void setTimeoutSeconds(int timeoutSeconds) { this.timeoutSeconds = timeoutSeconds; }
        public String getMemoryLimit() { return memoryLimit; }
        public void setMemoryLimit(String memoryLimit) { this.memoryLimit = memoryLimit; }
        public double getCpuLimit() { return cpuLimit; }
        public void setCpuLimit(double cpuLimit) { this.cpuLimit = cpuLimit; }
    }

    public static class Agent {
        private int maxDebugAttempts = 3;
        private int maxReviewAttempts = 2;
        /**
         * Runs one caller may start per hour. A single run costs several model
         * calls and the free tier allows 20 per day, so an unlimited setting lets
         * one person drain the whole allowance. Zero disables the cap.
         */
        private int maxRunsPerHour = 10;
        /**
         * How many runs execute at once. One by default: parallel runs multiply
         * quota use, and a double-clicked button should not cost double.
         */
        private int maxConcurrentRuns = 1;

        public int getMaxDebugAttempts() { return maxDebugAttempts; }
        public void setMaxDebugAttempts(int maxDebugAttempts) { this.maxDebugAttempts = maxDebugAttempts; }
        public int getMaxReviewAttempts() { return maxReviewAttempts; }
        public void setMaxReviewAttempts(int maxReviewAttempts) { this.maxReviewAttempts = maxReviewAttempts; }
        public int getMaxRunsPerHour() { return maxRunsPerHour; }
        public void setMaxRunsPerHour(int maxRunsPerHour) { this.maxRunsPerHour = maxRunsPerHour; }
        public int getMaxConcurrentRuns() { return maxConcurrentRuns; }
        public void setMaxConcurrentRuns(int maxConcurrentRuns) {
            this.maxConcurrentRuns = maxConcurrentRuns;
        }
    }

    public static class Auth {
        /**
         * Reject unauthenticated requests to everything except login and health.
         *
         * <p>False by default so local development needs no sign-in. It MUST be
         * true anywhere other people can reach the service: otherwise any visitor
         * can start runs that spend the operator's API quota and push with the
         * operator's GitHub token.
         */
        private boolean required = false;

        public boolean isRequired() { return required; }
        public void setRequired(boolean required) { this.required = required; }

        /** Signs session JWTs. Must be >= 32 bytes for HS256. */
        private String secretKey = "change-me-in-production-with-a-long-random-secret";
        /** Only for local development: pads a short secret instead of refusing to boot. */
        private boolean allowWeakSecret = true;
        private long tokenExpiryMinutes = 60 * 24 * 7;
        /** Set true behind HTTPS so the session cookie is never sent in the clear. */
        private boolean cookieSecure = false;

        private String githubClientId = "";
        private String githubClientSecret = "";
        private String githubRedirectUri = "http://localhost:8000/api/auth/github/callback";

        public String getSecretKey() { return secretKey; }
        public void setSecretKey(String secretKey) { this.secretKey = secretKey; }
        public boolean isAllowWeakSecret() { return allowWeakSecret; }
        public void setAllowWeakSecret(boolean allowWeakSecret) { this.allowWeakSecret = allowWeakSecret; }
        public long getTokenExpiryMinutes() { return tokenExpiryMinutes; }
        public void setTokenExpiryMinutes(long tokenExpiryMinutes) { this.tokenExpiryMinutes = tokenExpiryMinutes; }
        public boolean isCookieSecure() { return cookieSecure; }
        public void setCookieSecure(boolean cookieSecure) { this.cookieSecure = cookieSecure; }
        public String getGithubClientId() { return githubClientId; }
        public void setGithubClientId(String githubClientId) { this.githubClientId = githubClientId; }
        public String getGithubClientSecret() { return githubClientSecret; }
        public void setGithubClientSecret(String githubClientSecret) { this.githubClientSecret = githubClientSecret; }
        public String getGithubRedirectUri() { return githubRedirectUri; }
        public void setGithubRedirectUri(String githubRedirectUri) { this.githubRedirectUri = githubRedirectUri; }
    }

    public static class Redis {
        /** Off by default: correct for a single instance, and needs no server. */
        private boolean enabled = false;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
    }

    public static class Search {
        /** Use embedding similarity for file relevance instead of keyword scoring. */
        private boolean semanticEnabled = true;
        private int topK = 8;

        public boolean isSemanticEnabled() { return semanticEnabled; }
        public void setSemanticEnabled(boolean semanticEnabled) { this.semanticEnabled = semanticEnabled; }
        public int getTopK() { return topK; }
        public void setTopK(int topK) { this.topK = topK; }
    }

    public Llm getLlm() { return llm; }
    public Auth getAuth() { return auth; }
    public Redis getRedis() { return redis; }
    public Search getSearch() { return search; }
    public Github getGithub() { return github; }
    public Git getGit() { return git; }
    public Sandbox getSandbox() { return sandbox; }
    public Agent getAgent() { return agent; }

    public String getWorkspaceRoot() { return workspaceRoot; }
    public void setWorkspaceRoot(String workspaceRoot) { this.workspaceRoot = workspaceRoot; }

    public String getSampleRepoPath() { return sampleRepoPath; }
    public void setSampleRepoPath(String sampleRepoPath) { this.sampleRepoPath = sampleRepoPath; }

    public List<String> getCorsOrigins() { return corsOrigins; }
    public void setCorsOrigins(List<String> corsOrigins) { this.corsOrigins = corsOrigins; }
}
