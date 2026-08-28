package com.sweagent.agents;

import com.sweagent.domain.AgentState;
import com.sweagent.domain.Enums.LogLevel;
import com.sweagent.domain.Models.CodeAnalysis;
import com.sweagent.llm.LlmClient;
import com.sweagent.tools.FileTools;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/** Diagnoses the root cause from the issue plus the relevant source. */
@Component
public class AnalyzerAgent {

    private static final Logger log = LoggerFactory.getLogger(AnalyzerAgent.class);

    private static final String SYSTEM_INSTRUCTION = """
            You are the Code Analysis Agent. Identify the precise root cause of the reported
            issue. Cite concrete evidence from the source. Name the exact files and symbols that
            must change, and call out side effects the fix could introduce. Do not speculate
            beyond what the code shows.
            """;

    private static final int MAX_FILES = 6;
    private static final int MAX_LINES_PER_FILE = 300;

    private final LlmClient llmClient;
    private final FileTools fileTools;

    public AnalyzerAgent(LlmClient llmClient, FileTools fileTools) {
        this.llmClient = llmClient;
        this.fileTools = fileTools;
    }

    public AgentState run(AgentState state) {
        log.info("--- [Code Analysis Agent] Diagnosing root cause ---");

        Map<String, String> context = new LinkedHashMap<>();
        state.getRelevantFiles().stream().limit(MAX_FILES).forEach(path -> {
            try {
                context.put(path, fileTools.readFileSafe(
                        state.getWorkspacePath(), path, MAX_LINES_PER_FILE));
            } catch (Exception e) {
                log.debug("Could not read {}: {}", path, e.getMessage());
            }
        });

        StringBuilder sources = new StringBuilder();
        context.forEach((path, content) -> sources
                .append("--- ").append(path).append(" ---\n")
                .append(content).append("\n\n"));

        String prompt = """
                Issue: %s
                Details: %s

                Plan summary: %s

                Relevant source files:
                %s

                Diagnose the root cause and propose a fix strategy.
                """.formatted(
                state.getIssueTitle(),
                state.getIssueBody(),
                state.getPlan() == null ? "none" : state.getPlan().problemSummary(),
                sources);

        CodeAnalysis analysis = llmClient.generateStructured(prompt, CodeAnalysis.class, SYSTEM_INSTRUCTION, state.isDemoWorkspace());

        state.setAnalysis(analysis);
        state.setCurrentStep("analyzer");
        state.log("Code Analysis Agent",
                "Root cause identified in %s".formatted(
                        analysis.affectedFiles().isEmpty()
                                ? "an unspecified location"
                                : String.join(", ", analysis.affectedFiles())),
                LogLevel.INFO,
                Map.of("root_cause", analysis.rootCause(),
                        "affected_symbols", analysis.affectedSymbols()));
        return state;
    }
}
