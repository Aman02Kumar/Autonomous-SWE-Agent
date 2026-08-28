package com.sweagent.llm;

import com.sweagent.domain.Enums.RiskLevel;
import com.sweagent.domain.Models.CodeAnalysis;
import com.sweagent.domain.Models.CodeReview;
import com.sweagent.domain.Models.CoderPatchResponse;
import com.sweagent.domain.Models.DebuggerRemedy;
import com.sweagent.domain.Models.ExecutionPlan;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The mock/live boundary must be observable, and mocks must never fake approval. */
class MockFixturesTest {

    @Test
    void detectsTheDemoScenarioNarrowly() {
        assertThat(MockFixtures.isDemoScenario("Fix expired JWT tokens in verify_token")).isTrue();
        assertThat(MockFixtures.isDemoScenario("Optimise the CSV import pipeline")).isFalse();
    }

    @Test
    @DisplayName("a mocked review outside the demo must not approve anything")
    void genericReviewNeverApproves() {
        CodeReview review = MockFixtures.build(CodeReview.class, "refactor the billing ledger", true);

        assertThat(review.approved()).isFalse();
        assertThat(review.qualityScore()).isLessThanOrEqualTo(2);
        assertThat(review.riskAssessment()).isEqualTo(RiskLevel.HIGH);
        assertThat(review.summary()).contains("NO MODEL RESPONSE");
    }

    @Test
    void demoFixturesStillPowerTheBundledWalkthrough() {
        CodeReview review = MockFixtures.build(CodeReview.class, "expired token accepted by authentication middleware", true);
        assertThat(review.approved()).isTrue();

        CodeAnalysis analysis = MockFixtures.build(CodeAnalysis.class, "verify_token does not validate the exp claim", true);
        assertThat(analysis.rootCause()).contains("exp");
    }

    @Test
    void genericPlanIsSchemaValidButClearlyMarked() {
        ExecutionPlan plan = MockFixtures.build(ExecutionPlan.class, "add pagination to the reports endpoint", true);

        assertThat(plan.steps()).hasSizeGreaterThanOrEqualTo(2);
        assertThat(plan.problemSummary()).contains("NO MODEL RESPONSE");
        assertThat(plan.riskLevel()).isEqualTo(RiskLevel.HIGH);
    }

    @Test
    @DisplayName("demo fixtures must never reach a real repository")
    void demoFixturesAreGatedOnTheWorkspace() {
        // A real MERN repo whose plan mentions "expired/invalid JWT tokens" matches
        // the keyword markers. Serving the walkthrough fixture there once wrote a
        // Python src/auth/jwt.py into a JavaScript project and approved a red build.
        String realRepoPrompt =
                "Write unit tests for auth middleware covering token validation, "
                        + "missing headers, and expired/invalid JWT tokens.";

        assertThat(MockFixtures.isDemoScenario(realRepoPrompt)).isTrue();

        CoderPatchResponse patches =
                MockFixtures.build(CoderPatchResponse.class, realRepoPrompt, false);
        assertThat(patches.patches())
                .as("no fabricated file edits for a real workspace")
                .isEmpty();

        DebuggerRemedy remedy =
                MockFixtures.build(DebuggerRemedy.class, realRepoPrompt, false);
        assertThat(remedy.patches()).isEmpty();

        CodeReview review = MockFixtures.build(CodeReview.class, realRepoPrompt, false);
        assertThat(review.approved())
                .as("a fixture must never approve changes to a real repository")
                .isFalse();
    }

    @Test
    void stripsMarkdownFencesFromModelOutput() {
        assertThat(LlmClient.stripFences("```json\n{\"a\":1}\n```")).isEqualTo("{\"a\":1}");
        assertThat(LlmClient.stripFences("{\"a\":1}")).isEqualTo("{\"a\":1}");
    }
}
