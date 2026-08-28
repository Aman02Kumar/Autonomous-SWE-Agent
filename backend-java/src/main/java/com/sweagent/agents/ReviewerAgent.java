package com.sweagent.agents;

import com.sweagent.domain.AgentState;
import com.sweagent.domain.Enums.LogLevel;
import com.sweagent.domain.Enums.RiskLevel;
import com.sweagent.domain.Models.CodeReview;
import com.sweagent.domain.Models.TestResult;
import com.sweagent.llm.LlmClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/** Audits the diff for security, scope creep and quality before a human sees it. */
@Component
public class ReviewerAgent {

    private static final Logger log = LoggerFactory.getLogger(ReviewerAgent.class);

    private static final String SYSTEM_INSTRUCTION = """
            You are the Principal Security and Code Reviewer. Be strict and specific.
            Reject changes that introduce injection risks, hardcoded secrets, unvalidated input,
            or that touch files unrelated to the stated issue. If the test suite is still failing,
            do not approve unless the diff is provably safe regardless.
            """;

    private static final int MAX_FAILURE_OUTPUT = 2000;

    private final LlmClient llmClient;

    public ReviewerAgent(LlmClient llmClient) {
        this.llmClient = llmClient;
    }

    public AgentState run(AgentState state) {
        log.info("--- [Review Agent] Conducting automated code review ---");
        state.setReviewAttempts(state.getReviewAttempts() + 1);

        String prompt = """
                Issue title: %s

                Git diff for the proposed changes:
                %s

                Test results: %s

                Review strictly for:
                1. Security - injection, hardcoded secrets, unvalidated input, auth bypasses.
                2. Scope - were any files unrelated to the issue modified?
                3. Quality - error handling, style consistency, regression coverage.
                """.formatted(state.getIssueTitle(), state.getGitDiff(), testSummary(state));

        long mockCallsBefore = llmClient.mockCallCount();
        CodeReview review = llmClient.generateStructured(
                prompt, CodeReview.class, SYSTEM_INSTRUCTION, state.isDemoWorkspace());
        boolean fabricated = llmClient.mockCallCount() > mockCallsBefore;

        review = guardApproval(review, state, fabricated);
        state.setReview(review);
        state.setCurrentStep("reviewer");
        state.log("Review Agent",
                "Review %s (score: %d/10, risk: %s)".formatted(
                        review.approved() ? "APPROVED" : "REJECTED",
                        review.qualityScore(),
                        review.riskAssessment().value().toUpperCase()),
                review.approved() ? LogLevel.SUCCESS : LogLevel.WARNING,
                Map.of("approved", review.approved(),
                        "quality_score", review.qualityScore(),
                        "security_concerns", review.securityConcerns()));
        return state;
    }

    /**
     * Refuse to sign off a red build on output that was never reasoned about.
     *
     * <p>A scripted fixture has no knowledge of the diff it is "reviewing". When
     * one is served while tests are failing, an unguarded pipeline presents
     * "APPROVED 9/10, risk LOW" to the human gate -- the single most dangerous
     * thing this system can do. The verdict is overridden here rather than left
     * to prompt wording, because the guarantee must not depend on the model.
     */
    private CodeReview guardApproval(CodeReview review, AgentState state, boolean fabricated) {
        TestResult last = state.lastTestResult();
        boolean testsFailing = last != null && !last.passed();

        if (!fabricated || !review.approved()) {
            return review;
        }

        if (testsFailing) {
            log.error("Overriding a fabricated APPROVAL for run {}: the test suite is failing "
                    + "and no real review took place.", state.getRunId());
            return new CodeReview(false, RiskLevel.HIGH,
                    "APPROVAL WITHHELD. The review model was unreachable, so this verdict came "
                            + "from a scripted placeholder that never examined the diff - and the "
                            + "test suite is still failing (" + last.failedTests() + " failed). "
                            + "Review these changes manually before approving.",
                    List.of("No security review was performed."),
                    List.of(), 1,
                    "Configure a reachable model, or review the diff by hand.");
        }

        // Tests pass, but nothing actually reviewed the diff. Flag it rather than
        // presenting a placeholder score as a real audit.
        log.warn("Review for run {} came from a fixture; downgrading confidence.", state.getRunId());
        return new CodeReview(review.approved(), RiskLevel.MEDIUM,
                "[UNREVIEWED] The review model was unreachable; this summary is a placeholder, "
                        + "not an audit. Tests pass, but no security or scope review took place.",
                List.of("No security review was performed."),
                review.scopeViolations(), Math.min(review.qualityScore(), 5),
                review.feedbackForCoder());
    }

    /**
     * Report the real outcome. Claiming the suite passed regardless -- as an earlier
     * version did -- means the reviewer approves failing patches on false premises.
     */
    private String testSummary(AgentState state) {
        TestResult last = state.lastTestResult();
        if (last == null) {
            return "No tests were executed. Treat regression risk as UNVERIFIED.";
        }
        if (last.unverified()) {
            // "No tests exist" and "tests are failing" demand different verdicts.
            return """
                    The repository contains NO TESTS, so nothing about these changes was
                    verified. This is not a test failure - there was nothing to run.
                    Judge the diff on inspection alone, and treat regression risk as
                    entirely unverified.""";
        }
        if (last.passed()) {
            return "All tests passed: %d/%d (%s, %s sandbox).".formatted(
                    last.passedTests(), last.totalTests(),
                    last.framework(), last.sandboxMode().value());
        }
        String names = last.failedTestNames().isEmpty()
                ? "unnamed"
                : String.join(", ", last.failedTestNames().stream().limit(5).toList());
        String output = last.rawOutput();
        if (output.length() > MAX_FAILURE_OUTPUT) {
            output = output.substring(output.length() - MAX_FAILURE_OUTPUT);
        }
        return """
                TESTS ARE STILL FAILING after %d self-healing attempts: %d/%d failed (%s).
                Do NOT approve unless the diff is provably safe despite this.
                Failure output:
                %s""".formatted(
                state.getDebugAttempts(), last.failedTests(), last.totalTests(), names, output);
    }
}
