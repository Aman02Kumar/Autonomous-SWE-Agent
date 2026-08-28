package com.sweagent.agents;

import com.sweagent.config.AgentProperties;
import com.sweagent.domain.AgentState;
import com.sweagent.domain.Enums.LogLevel;
import com.sweagent.domain.Models.CodeSymbol;
import com.sweagent.search.VectorStore;
import com.sweagent.tools.CodeIntelligence;
import com.sweagent.tools.FileTools;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Scans the workspace and narrows it to the files worth reading.
 *
 * <p>Prefers embedding similarity over keyword scoring: a query about "expired
 * tokens" should surface {@code verify_token} even when neither the filename nor
 * the body contains the word "expired". Falls back to keyword ranking when
 * indexing yields nothing.
 */
@Component
public class ExplorerAgent {

    private static final Logger log = LoggerFactory.getLogger(ExplorerAgent.class);

    private final FileTools fileTools;
    private final CodeIntelligence codeIntelligence;
    private final VectorStore vectorStore;
    private final AgentProperties properties;

    public ExplorerAgent(FileTools fileTools, CodeIntelligence codeIntelligence,
                         VectorStore vectorStore, AgentProperties properties) {
        this.fileTools = fileTools;
        this.codeIntelligence = codeIntelligence;
        this.vectorStore = vectorStore;
        this.properties = properties;
    }

    public AgentState run(AgentState state) {
        log.info("--- [Repo Explorer Agent] Scanning workspace: {} ---", state.getWorkspacePath());

        state.setRepoFileTree(fileTools.listFilesRecursive(state.getWorkspacePath()));

        List<String> keywords = new ArrayList<>();
        keywords.add(state.getIssueTitle());
        keywords.add(state.getIssueBody());
        if (state.getPlan() != null) {
            keywords.addAll(state.getPlan().likelyRootCauseAreas());
            state.getPlan().steps().forEach(step -> keywords.add(step.targetArea()));
            keywords.add(state.getPlan().problemSummary());
        }

        List<CodeSymbol> symbols = codeIntelligence.extractSymbols(state.getWorkspacePath());
        String retrieval = "keyword";
        List<String> relevant = List.of();

        if (properties.getSearch().isSemanticEnabled()) {
            try {
                int indexed = vectorStore.indexWorkspace(state.getWorkspacePath(), null);
                if (indexed > 0) {
                    String query = String.join(" ", keywords).strip();
                    relevant = vectorStore.findRelevantFiles(
                            state.getWorkspacePath(), query, properties.getSearch().getTopK());
                    retrieval = vectorStore.backend();
                }
            } catch (Exception e) {
                // Retrieval quality is not worth failing a run over.
                log.warn("Semantic indexing failed ({}); falling back to keyword ranking.",
                        e.getMessage());
            }
        }

        if (relevant.isEmpty()) {
            relevant = codeIntelligence.findRelevantFiles(state.getWorkspacePath(), keywords);
            retrieval = "keyword";
        } else {
            // Union with the keyword ranking: embeddings can miss an exact
            // filename match that the issue named outright.
            LinkedHashSet<String> merged = new LinkedHashSet<>(relevant);
            codeIntelligence.findRelevantFiles(state.getWorkspacePath(), keywords)
                    .stream().limit(3).forEach(merged::add);
            relevant = new ArrayList<>(merged);
        }

        state.setRelevantFiles(relevant);
        state.setCurrentStep("explorer");
        state.log("Repo Explorer Agent",
                "Identified %d relevant files from %d total and %d symbols [%s retrieval, %s parser]"
                        .formatted(relevant.size(), state.getRepoFileTree().size(), symbols.size(),
                                retrieval, codeIntelligence.parserBackend()),
                LogLevel.INFO,
                Map.of("relevant_files", relevant,
                        "retrieval_backend", retrieval,
                        "parser_backend", codeIntelligence.parserBackend(),
                        "symbol_count", symbols.size()));
        return state;
    }
}
