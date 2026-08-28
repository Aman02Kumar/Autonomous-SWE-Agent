package com.sweagent.agents;

import com.sweagent.domain.AgentState;
import com.sweagent.domain.Enums.LogLevel;
import com.sweagent.domain.Models.DebuggerRemedy;
import com.sweagent.domain.Models.FilePatch;
import com.sweagent.domain.Models.TestResult;
import com.sweagent.llm.LlmClient;
import com.sweagent.tools.GitTools;
import com.sweagent.tools.PatchTools;
import com.sweagent.tools.PatchTools.PatchOutcome;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.Map;

/** Reads a failing suite's output and applies a corrective patch. */
@Component
public class DebuggerAgent {

    private static final Logger log = LoggerFactory.getLogger(DebuggerAgent.class);

    private static final String SYSTEM_INSTRUCTION = """
            You are the Debugging Agent. Read the test failure output and stack traces, work out
            precisely why the previous patch failed, and produce corrected patches. Fix the actual
            defect; never weaken or delete a test to make it pass.
            """;

    private static final int MAX_OUTPUT_CHARS = 6000;

    private final LlmClient llmClient;
    private final PatchTools patchTools;
    private final GitTools gitTools;

    public DebuggerAgent(LlmClient llmClient, PatchTools patchTools, GitTools gitTools) {
        this.llmClient = llmClient;
        this.patchTools = patchTools;
        this.gitTools = gitTools;
    }

    public AgentState run(AgentState state) {
        state.setDebugAttempts(state.getDebugAttempts() + 1);
        log.info("--- [Debugging Agent] Attempt {}/{} ---",
                state.getDebugAttempts(), state.getMaxDebugAttempts());

        TestResult lastResult = state.lastTestResult();
        String failureOutput = lastResult == null ? "No output" : tail(lastResult.rawOutput());

        String prompt = """
                The test suite failed during verification.
                Original issue: %s

                Current diff:
                %s

                Test failure output:
                %s

                Diagnose why the tests failed and provide corrected surgical patches.
                """.formatted(state.getIssueTitle(), state.getGitDiff(), failureOutput);

        DebuggerRemedy remedy =
                llmClient.generateStructured(prompt, DebuggerRemedy.class, SYSTEM_INSTRUCTION, state.isDemoWorkspace());

        int applied = 0;
        for (FilePatch patch : remedy.patches()) {
            PatchOutcome outcome = patchTools.applySurgicalPatch(
                    state.getWorkspacePath(), patch.filePath(),
                    patch.originalSnippet(), patch.modifiedSnippet(), patch.allowFullRewrite());
            if (outcome.success()) {
                state.getModifiedPatches().add(patch);
                applied++;
            } else {
                log.warn("Debugger patch could not be applied: {}", outcome.message());
            }
        }

        // Keep the diff in step with what the debugger just changed.
        String refreshed = gitTools.diffAgainstHead(Path.of(state.getWorkspacePath()));
        if (refreshed != null && !refreshed.isBlank()) {
            state.setGitDiff(refreshed);
        }

        if (applied == 0 && !remedy.patches().isEmpty()) {
            state.log("Debugging Agent",
                    "None of the %d proposed patches could be applied (snippets did not match "
                            + "the current file contents).".formatted(remedy.patches().size()),
                    LogLevel.ERROR);
        }

        state.setCurrentStep("debugger");
        state.log("Debugging Agent",
                "Diagnosis: %s (attempt %d)".formatted(
                        abbreviate(remedy.diagnosis()), state.getDebugAttempts()),
                LogLevel.WARNING,
                Map.of("diagnosis", remedy.diagnosis(), "patches_applied", applied));
        return state;
    }

    private static String tail(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= MAX_OUTPUT_CHARS
                ? text
                : text.substring(text.length() - MAX_OUTPUT_CHARS);
    }

    private static String abbreviate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= 150 ? text : text.substring(0, 150) + "...";
    }
}
