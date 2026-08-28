package com.sweagent.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.sweagent.domain.Enums.LogLevel;
import com.sweagent.domain.Enums.RiskLevel;
import com.sweagent.domain.Enums.SandboxMode;
import com.sweagent.domain.Enums.StepStatus;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Structured outputs the agents produce, mirroring the Pydantic schemas in the
 * Python backend field-for-field so the same frontend consumes either.
 *
 * <p>Records are immutable; the compact constructors normalise nulls to empty
 * collections so a partial LLM response can never NPE downstream.
 */
public final class Models {

    private Models() {
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PlanStep(
            int id,
            String description,
            String targetArea,
            StepStatus status
    ) {
        public PlanStep {
            description = description == null ? "" : description;
            targetArea = targetArea == null ? "unknown" : targetArea;
            status = status == null ? StepStatus.PENDING : status;
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ExecutionPlan(
            String problemSummary,
            List<String> likelyRootCauseAreas,
            List<PlanStep> steps,
            RiskLevel riskLevel
    ) {
        public ExecutionPlan {
            problemSummary = problemSummary == null ? "" : problemSummary;
            likelyRootCauseAreas = likelyRootCauseAreas == null ? List.of() : List.copyOf(likelyRootCauseAreas);
            steps = steps == null ? List.of() : List.copyOf(steps);
            riskLevel = riskLevel == null ? RiskLevel.LOW : riskLevel;
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CodeAnalysis(
            String rootCause,
            List<String> affectedFiles,
            List<String> affectedSymbols,
            String evidence,
            String proposedFixStrategy,
            List<String> potentialSideEffects,
            List<String> requiredTests
    ) {
        public CodeAnalysis {
            rootCause = rootCause == null ? "" : rootCause;
            affectedFiles = affectedFiles == null ? List.of() : List.copyOf(affectedFiles);
            affectedSymbols = affectedSymbols == null ? List.of() : List.copyOf(affectedSymbols);
            evidence = evidence == null ? "" : evidence;
            proposedFixStrategy = proposedFixStrategy == null ? "" : proposedFixStrategy;
            potentialSideEffects = potentialSideEffects == null ? List.of() : List.copyOf(potentialSideEffects);
            requiredTests = requiredTests == null ? List.of() : List.copyOf(requiredTests);
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record FilePatch(
            String filePath,
            String originalSnippet,
            String modifiedSnippet,
            String explanation,
            /*
             * Off by default: a snippet that fails to match must never silently
             * clobber the whole file.
             */
            boolean allowFullRewrite
    ) {
        public FilePatch {
            filePath = filePath == null ? "" : filePath;
            originalSnippet = originalSnippet == null ? "" : originalSnippet;
            modifiedSnippet = modifiedSnippet == null ? "" : modifiedSnippet;
            explanation = explanation == null ? "" : explanation;
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TestResult(
            String framework,
            SandboxMode sandboxMode,
            boolean passed,
            int totalTests,
            int passedTests,
            int failedTests,
            List<String> failedTestNames,
            String rawOutput,
            String errorSummary,
            /*
             * The suite ran but contained no tests. Distinct from failure: there
             * is nothing to fix, and nothing was verified either. Conflating the
             * two sends the debugger chasing a defect that does not exist.
             */
            boolean noTestsFound
    ) {
        public TestResult {
            framework = framework == null ? "unknown" : framework;
            sandboxMode = sandboxMode == null ? SandboxMode.LOCAL : sandboxMode;
            failedTestNames = failedTestNames == null ? List.of() : List.copyOf(failedTestNames);
            rawOutput = rawOutput == null ? "" : rawOutput;
        }

        /** Convenience for the common case where tests were found and run. */
        public TestResult(String framework, SandboxMode sandboxMode, boolean passed,
                          int totalTests, int passedTests, int failedTests,
                          List<String> failedTestNames, String rawOutput, String errorSummary) {
            this(framework, sandboxMode, passed, totalTests, passedTests, failedTests,
                    failedTestNames, rawOutput, errorSummary, false);
        }

        /** True when the run neither proved nor disproved anything. */
        public boolean unverified() {
            return noTestsFound;
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CodeReview(
            boolean approved,
            RiskLevel riskAssessment,
            String summary,
            List<String> securityConcerns,
            List<String> scopeViolations,
            int qualityScore,
            String feedbackForCoder
    ) {
        public CodeReview {
            riskAssessment = riskAssessment == null ? RiskLevel.LOW : riskAssessment;
            summary = summary == null ? "" : summary;
            securityConcerns = securityConcerns == null ? List.of() : List.copyOf(securityConcerns);
            scopeViolations = scopeViolations == null ? List.of() : List.copyOf(scopeViolations);
            qualityScore = Math.clamp(qualityScore, 1, 10);
        }
    }

    /** A single entry in the run's activity stream. */
    public record AgentLogEntry(
            String timestamp,
            String agentName,
            String message,
            LogLevel level,
            Map<String, Object> metadata
    ) {
        public AgentLogEntry {
            timestamp = timestamp == null ? Instant.now().toString() : timestamp;
            level = level == null ? LogLevel.INFO : level;
            metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
        }

        public static AgentLogEntry of(String agent, String message, LogLevel level) {
            return new AgentLogEntry(Instant.now().toString(), agent, message, level, Map.of());
        }

        public static AgentLogEntry of(String agent, String message, LogLevel level,
                                       Map<String, Object> metadata) {
            return new AgentLogEntry(Instant.now().toString(), agent, message, level, metadata);
        }

        /** Serialised shape must match the Python backend's log dictionaries. */
        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("timestamp", timestamp);
            map.put("agent_name", agentName);
            map.put("message", message);
            map.put("level", level.value());
            map.put("metadata", metadata);
            return map;
        }
    }

    /** Coder agent's structured response. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CoderPatchResponse(List<FilePatch> patches) {
        public CoderPatchResponse {
            patches = patches == null ? List.of() : List.copyOf(patches);
        }
    }

    /** Debugger agent's structured response. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DebuggerRemedy(String diagnosis, List<FilePatch> patches) {
        public DebuggerRemedy {
            diagnosis = diagnosis == null ? "" : diagnosis;
            patches = patches == null ? List.of() : List.copyOf(patches);
        }
    }

    /** A symbol discovered by the code-intelligence parser. */
    public record CodeSymbol(String name, String type, String file, int line) {
    }

    public static <T> List<T> mutable(List<T> source) {
        return source == null ? new ArrayList<>() : new ArrayList<>(source);
    }
}
