package com.sweagent.config;

import com.sweagent.domain.Enums.LlmMode;
import com.sweagent.llm.LlmClient;
import com.sweagent.tools.GitTools;
import com.sweagent.tools.SandboxRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Announces which subsystems are live and which are on fallbacks.
 *
 * <p>Running on mocks is a legitimate mode; running on mocks without knowing it
 * is not. These warnings make the difference visible at startup.
 */
@Component
public class StartupReporter {

    private static final Logger log = LoggerFactory.getLogger(StartupReporter.class);
    private static final String RULE = "=".repeat(72);

    private final AgentProperties properties;
    private final LlmClient llmClient;
    private final SandboxRunner sandboxRunner;
    private final GitTools gitTools;

    public StartupReporter(AgentProperties properties, LlmClient llmClient,
                           SandboxRunner sandboxRunner, GitTools gitTools) {
        this.properties = properties;
        this.llmClient = llmClient;
        this.sandboxRunner = sandboxRunner;
        this.gitTools = gitTools;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void report() {
        if (llmClient.mode() == LlmMode.MOCK) {
            log.warn("""
                    {}
                      STARTING IN MOCK MODE - no Gemini API key configured.
                      Agents will return scripted placeholders, not real reasoning.
                      Set SWE_LLM_API_KEY (or swe.llm.api-key) to enable live inference.
                    {}""", RULE, RULE);
        }

        if (!"docker".equalsIgnoreCase(properties.getSandbox().getMode())) {
            log.warn("Sandbox mode is '{}' - tests run as local subprocesses on this host with "
                            + "no isolation. Set swe.sandbox.mode=docker for a contained sandbox.",
                    properties.getSandbox().getMode());
        } else if (!sandboxRunner.dockerAvailable()) {
            log.warn("Sandbox mode is docker but the docker CLI was not found on PATH; "
                    + "tests will fall back to the local runner.");
        }

        String token = properties.getGithub().getToken();
        if (token == null || token.isBlank()) {
            log.warn("No GitHub token configured - GitHub calls return simulated payloads and "
                    + "no pull requests will be created.");
        }

        if (!gitTools.gitAvailable()) {
            log.warn("git was not found on PATH - branches, commits and pushes are unavailable.");
        }
    }
}
