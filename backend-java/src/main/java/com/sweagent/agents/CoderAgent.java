package com.sweagent.agents;

import com.sweagent.domain.AgentState;
import com.sweagent.domain.Enums.LogLevel;
import com.sweagent.domain.Models.CoderPatchResponse;
import com.sweagent.domain.Models.FilePatch;
import com.sweagent.llm.LlmClient;
import com.sweagent.tools.FileTools;
import com.sweagent.tools.GitTools;
import com.sweagent.tools.PatchTools;
import com.sweagent.tools.PatchTools.PatchOutcome;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Generates and applies minimal patches, then captures the resulting diff. */
@Component
public class CoderAgent {

    private static final Logger log = LoggerFactory.getLogger(CoderAgent.class);

    private static final String SYSTEM_INSTRUCTION = """
            You are the Autonomous Coding Agent. Produce the smallest correct change.
            Each patch must quote an original_snippet that appears verbatim in the file, and a
            modified_snippet to replace it. Never rewrite a whole file when a targeted
            replacement will do. Match the surrounding code's style exactly.
            """;

    private static final int MAX_FILES = 5;
    private static final int MAX_LINES_PER_FILE = 300;

    private final LlmClient llmClient;
    private final FileTools fileTools;
    private final PatchTools patchTools;
    private final GitTools gitTools;

    public CoderAgent(LlmClient llmClient, FileTools fileTools,
                      PatchTools patchTools, GitTools gitTools) {
        this.llmClient = llmClient;
        this.fileTools = fileTools;
        this.patchTools = patchTools;
        this.gitTools = gitTools;
    }

    public AgentState run(AgentState state) {
        log.info("--- [Coding Agent] Generating code patches ---");

        List<String> targets = state.getAnalysis() != null && !state.getAnalysis().affectedFiles().isEmpty()
                ? state.getAnalysis().affectedFiles()
                : state.getRelevantFiles();

        Map<String, String> originals = new LinkedHashMap<>();
        targets.stream().limit(MAX_FILES).forEach(path -> {
            try {
                originals.put(path, fileTools.readFileSafe(
                        state.getWorkspacePath(), path, MAX_LINES_PER_FILE));
            } catch (Exception e) {
                log.debug("Could not read {}: {}", path, e.getMessage());
            }
        });

        StringBuilder sources = new StringBuilder();
        originals.forEach((path, content) -> sources
                .append("--- ").append(path).append(" ---\n")
                .append(content).append("\n\n"));

        String feedback = state.getReview() != null && !state.getReview().approved()
                ? "\nA previous attempt was rejected in review. Address this feedback: "
                + state.getReview().feedbackForCoder()
                : "";

        String prompt = """
                Issue: %s
                Fix strategy: %s
                Affected symbols: %s%s

                Current file contents:
                %s

                Generate surgical code modifications.
                """.formatted(
                state.getIssueTitle(),
                state.getAnalysis() == null ? "Implement the required solution"
                        : state.getAnalysis().proposedFixStrategy(),
                state.getAnalysis() == null ? List.of() : state.getAnalysis().affectedSymbols(),
                feedback,
                sources);

        CoderPatchResponse response =
                llmClient.generateStructured(prompt, CoderPatchResponse.class, SYSTEM_INSTRUCTION, state.isDemoWorkspace());

        Map<String, String> modified = new LinkedHashMap<>(originals);
        List<FilePatch> applied = new ArrayList<>();

        for (FilePatch patch : response.patches()) {
            PatchOutcome outcome = patchTools.applySurgicalPatch(
                    state.getWorkspacePath(), patch.filePath(),
                    patch.originalSnippet(), patch.modifiedSnippet(), patch.allowFullRewrite());

            if (outcome.success()) {
                applied.add(patch);
                try {
                    modified.put(patch.filePath(),
                            fileTools.readFileSafe(state.getWorkspacePath(), patch.filePath()));
                } catch (Exception ignored) {
                    // File read-back is best effort; the git diff below is authoritative.
                }
            }
            state.log("Coding Agent", outcome.message(),
                    outcome.success() ? LogLevel.SUCCESS : LogLevel.WARNING);
        }

        state.setModifiedPatches(applied);

        // Prefer a real git diff: it covers every changed file, not only those the
        // coder happened to read into context.
        String diff = gitTools.diffAgainstHead(Path.of(state.getWorkspacePath()));
        if (diff == null || diff.isBlank()) {
            diff = patchTools.generateUnifiedDiff(originals, modified);
        }
        state.setGitDiff(diff);
        state.setCurrentStep("coder");
        return state;
    }
}
