package com.sweagent.api;

import com.sweagent.api.Dtos.RootResponse;
import com.sweagent.api.Dtos.SettingsResponse;
import com.sweagent.config.AgentProperties;
import com.sweagent.domain.Enums.LlmMode;
import com.sweagent.domain.Enums.SandboxMode;
import com.sweagent.llm.LlmClient;
import com.sweagent.search.VectorStore;
import com.sweagent.service.EventBus;
import com.sweagent.tools.CodeIntelligence;
import com.sweagent.tools.GitTools;
import com.sweagent.tools.SandboxRunner;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

/**
 * Reports what the system is actually doing.
 *
 * <p>Read-only: unlike the Python backend this does not accept runtime key
 * updates, because writing secrets back into a config file is a poor fit for a
 * JVM deployment. Configure credentials through the environment or a secrets
 * manager instead.
 */
@RestController
public class SettingsController {

    private final AgentProperties properties;
    private final LlmClient llmClient;
    private final SandboxRunner sandboxRunner;
    private final GitTools gitTools;
    private final EventBus eventBus;
    private final CodeIntelligence codeIntelligence;
    private final VectorStore vectorStore;

    public SettingsController(AgentProperties properties, LlmClient llmClient,
                              SandboxRunner sandboxRunner, GitTools gitTools,
                              EventBus eventBus, CodeIntelligence codeIntelligence,
                              VectorStore vectorStore) {
        this.properties = properties;
        this.llmClient = llmClient;
        this.sandboxRunner = sandboxRunner;
        this.gitTools = gitTools;
        this.eventBus = eventBus;
        this.codeIntelligence = codeIntelligence;
        this.vectorStore = vectorStore;
    }

    private boolean oauthConfigured() {
        var auth = properties.getAuth();
        return auth.getGithubClientId() != null && !auth.getGithubClientId().isBlank()
                && auth.getGithubClientSecret() != null && !auth.getGithubClientSecret().isBlank();
    }

    /**
     * Three distinct states, not two. "OAuth is configured" and "sign-in is
     * actually enforced" are different things, and reporting them as one hides
     * the case that matters: a deployment where login exists but is optional.
     */
    private String authMode() {
        if (!oauthConfigured()) {
            return "dev-stub";
        }
        return properties.getAuth().isRequired() ? "oauth-enforced" : "oauth-optional";
    }

    @GetMapping("/")
    public RootResponse root() {
        return new RootResponse(
                "Autonomous Software Engineering Agent API",
                "online",
                "java-spring-boot",
                llmClient.mode().value(),
                properties.getSandbox().getMode(),
                hasGithubToken() ? "live" : "simulated",
                eventBus.backend(),
                "/swagger-ui.html (not enabled) - see /actuator/health");
    }

    @GetMapping("/api/settings")
    public SettingsResponse settings() {
        SandboxMode effective = sandboxRunner.effectiveMode();
        boolean dockerAvailable = sandboxRunner.dockerAvailable();
        List<String> warnings = new ArrayList<>();

        if (llmClient.mode() == LlmMode.MOCK) {
            warnings.add("No Gemini API key: agents return scripted placeholders, not real reasoning.");
        }
        if ("docker".equalsIgnoreCase(properties.getSandbox().getMode()) && !dockerAvailable) {
            warnings.add("Sandbox mode is docker but the docker CLI was not found; tests run "
                    + "locally without isolation.");
        } else if (effective == SandboxMode.LOCAL) {
            warnings.add("Tests run as local subprocesses on this host with no isolation.");
        }
        if (!hasGithubToken()) {
            warnings.add("No GitHub token: pull requests are simulated, not created.");
        }
        if (!gitTools.gitAvailable()) {
            warnings.add("git is not installed: branches, commits and pushes are unavailable.");
        }
        if ("in-process".equals(eventBus.backend())) {
            warnings.add("In-process event bus: live updates break if more than one instance runs.");
        }
        if (!oauthConfigured()) {
            warnings.add("GitHub OAuth is not configured: /api/auth/me returns a labelled "
                    + "dev-stub identity, nobody is really signed in.");
        }
        if (!properties.getAuth().isRequired()) {
            warnings.add("Sign-in is NOT enforced: any caller can start runs that spend this "
                    + "server's API quota and push with its GitHub token. Set "
                    + "swe.auth.required=true before exposing this service to anyone else.");
        }
        if ("lexical".equals(vectorStore.backend())) {
            warnings.add("Code retrieval uses hashed lexical vectors, not semantic embeddings. "
                    + "Configure an API key for genuine semantic search.");
        }
        if ("regex".equals(codeIntelligence.parserBackend())) {
            warnings.add("Native tree-sitter grammars could not load on this platform, so "
                    + "sources are parsed with regexes. Multi-line declarations may be missed.");
        }

        return new SettingsResponse(
                llmClient.mode().value(),
                properties.getLlm().getModel(),
                llmClient.mode() == LlmMode.LIVE,
                llmClient.mockCallCount(),
                llmClient.liveCallCount(),

                properties.getSandbox().getMode(),
                effective.value(),
                dockerAvailable,

                hasGithubToken() ? "live" : "simulated",
                hasGithubToken(),
                gitTools.gitAvailable(),
                eventBus.backend(),
                codeIntelligence.parserBackend(),
                vectorStore.backend(),
                authMode(),
                llmClient.retryCount(),

                // "latest" aliases first: they survive model retirements.
                List.of("gemini-flash-latest", "gemini-flash-lite-latest", "gemini-pro-latest",
                        "gemini-3.7-flash", "gemini-3.6-flash", "gemini-3.5-flash"),
                warnings);
    }

    private boolean hasGithubToken() {
        String token = properties.getGithub().getToken();
        return token != null && !token.isBlank();
    }
}
