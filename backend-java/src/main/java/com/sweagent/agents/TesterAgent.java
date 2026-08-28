package com.sweagent.agents;

import com.sweagent.domain.AgentState;
import com.sweagent.domain.Enums.LogLevel;
import com.sweagent.domain.Enums.SandboxMode;
import com.sweagent.domain.Models.TestResult;
import com.sweagent.tools.SandboxRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.Map;

/** Runs the target repository's suite and records which sandbox actually ran it. */
@Component
public class TesterAgent {

    private static final Logger log = LoggerFactory.getLogger(TesterAgent.class);

    private final SandboxRunner sandboxRunner;

    public TesterAgent(SandboxRunner sandboxRunner) {
        this.sandboxRunner = sandboxRunner;
    }

    public AgentState run(AgentState state) {
        log.info("--- [Test Agent] Executing automated tests ---");

        TestResult result = sandboxRunner.runTests(Path.of(state.getWorkspacePath()));
        state.getTestResults().add(result);
        state.setCurrentStep("tester");

        // Name the runner explicitly: a local fallback must never read as isolation.
        String sandboxLabel = result.sandboxMode() == SandboxMode.DOCKER
                ? "Docker sandbox"
                : "local subprocess (NOT isolated)";

        String summary = result.unverified()
                ? "No tests found in %s (%s runner). These changes are UNVERIFIED."
                .formatted(sandboxLabel, result.framework())
                : "Tests complete in %s: %d passed, %d failed (%s)".formatted(
                sandboxLabel, result.passedTests(), result.failedTests(), result.framework());

        LogLevel level = result.unverified() ? LogLevel.WARNING
                : (result.passed() ? LogLevel.SUCCESS : LogLevel.ERROR);

        state.log("Test Agent", summary, level,
                Map.of("passed", result.passed(),
                        "total", result.totalTests(),
                        "no_tests_found", result.noTestsFound(),
                        "sandbox_mode", result.sandboxMode().value(),
                        "failed_tests", result.failedTestNames(),
                        "raw_output", truncate(result.rawOutput())));
        return state;
    }

    private static String truncate(String text) {
        return text.length() <= 500 ? text : text.substring(0, 500);
    }
}
