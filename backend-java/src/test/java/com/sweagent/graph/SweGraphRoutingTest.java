package com.sweagent.graph;

import com.sweagent.config.AgentProperties;
import com.sweagent.domain.AgentState;
import com.sweagent.domain.Enums.RiskLevel;
import com.sweagent.domain.Enums.RunStatus;
import com.sweagent.domain.Enums.SandboxMode;
import com.sweagent.domain.Models.CodeReview;
import com.sweagent.domain.Models.TestResult;
import com.sweagent.graph.SweGraph.Node;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Routing is pure logic, so it is tested without standing up any agents. */
class SweGraphRoutingTest {

    private SweGraph graph;

    @BeforeEach
    void setUp() {
        // Routing never touches the collaborators, so nulls are safe here and keep
        // the test focused on the transition table.
        graph = new SweGraph(null, null, null, null, null, null, null, null, null,
                new AgentProperties());
    }

    private static TestResult result(boolean passed) {
        return new TestResult("pytest", SandboxMode.LOCAL, passed,
                1, passed ? 1 : 0, passed ? 0 : 1, List.of(), "", null);
    }

    private static AgentState state() {
        AgentState state = new AgentState();
        state.setRunId("run_test");
        state.setMaxDebugAttempts(3);
        state.setMaxReviewAttempts(2);
        return state;
    }

    @Test
    void linearStagesAdvanceInOrder() {
        AgentState state = state();
        assertThat(graph.nextNode(Node.PLANNER, state)).isEqualTo(Node.EXPLORER);
        assertThat(graph.nextNode(Node.EXPLORER, state)).isEqualTo(Node.ANALYZER);
        assertThat(graph.nextNode(Node.ANALYZER, state)).isEqualTo(Node.CODER);
        assertThat(graph.nextNode(Node.CODER, state)).isEqualTo(Node.TESTER);
        assertThat(graph.nextNode(Node.DEBUGGER, state)).isEqualTo(Node.TESTER);
    }

    @Test
    void passingTestsGoStraightToReview() {
        AgentState state = state();
        state.getTestResults().add(result(true));
        assertThat(graph.routeAfterTester(state)).isEqualTo(Node.REVIEWER);
    }

    @Test
    void failingTestsTriggerTheDebuggerWhileBudgetRemains() {
        AgentState state = state();
        state.getTestResults().add(result(false));
        state.setDebugAttempts(0);
        assertThat(graph.routeAfterTester(state)).isEqualTo(Node.DEBUGGER);
    }

    @Test
    @DisplayName("an exhausted debug budget still routes through review")
    void exhaustedDebugBudgetStillReachesReview() {
        AgentState state = state();
        state.getTestResults().add(result(false));
        state.setDebugAttempts(3);

        // A human approving a red build needs the risk assessment most of all,
        // so review must not be skipped in the most dangerous case.
        assertThat(graph.routeAfterTester(state)).isEqualTo(Node.REVIEWER);
    }

    @Test
    @DisplayName("an empty suite skips the debug loop instead of burning three attempts on it")
    void unverifiedResultGoesStraightToReview() {
        AgentState state = state();
        state.getTestResults().add(new TestResult("pytest", SandboxMode.DOCKER, false,
                0, 0, 0, List.of(), "no tests ran", "No tests were found", true));
        state.setDebugAttempts(0);

        // There is no defect to repair, so the debugger has nothing to work with.
        assertThat(graph.routeAfterTester(state)).isEqualTo(Node.REVIEWER);
    }

    @Test
    @DisplayName("an empty repository fails immediately rather than running every agent")
    void emptyWorkspaceStopsBeforePlanning() {
        AgentState state = state();
        state.setRepoFileTree(List.of());

        AgentState result = graph.execute(state, event -> { });

        assertThat(result.getStatus()).isEqualTo(RunStatus.FAILED);
        assertThat(result.getError()).contains("no files");
        // Nothing ran, so nothing can claim to have been analysed.
        assertThat(result.getPlan()).isNull();
        assertThat(result.getAnalysis()).isNull();
    }

    @Test
    void approvedReviewReachesTheHumanGate() {
        AgentState state = state();
        state.setReview(new CodeReview(true, RiskLevel.LOW, "ok", List.of(), List.of(), 9, null));
        assertThat(graph.routeAfterReviewer(state)).isEqualTo(Node.HUMAN_APPROVAL);
    }

    @Test
    void rejectedReviewLoopsBackToTheCoderWithinBudget() {
        AgentState state = state();
        state.setReview(new CodeReview(false, RiskLevel.HIGH, "no", List.of(), List.of(), 2, "fix it"));
        state.setReviewAttempts(1);
        assertThat(graph.routeAfterReviewer(state)).isEqualTo(Node.CODER);

        state.setReviewAttempts(2);
        assertThat(graph.routeAfterReviewer(state)).isEqualTo(Node.HUMAN_APPROVAL);
    }

    @Test
    @DisplayName("nothing proceeds past the human gate without approval")
    void humanGateBlocksUntilApproved() {
        AgentState state = state();
        state.setHumanApproved(false);
        assertThat(graph.nextNode(Node.HUMAN_APPROVAL, state)).isEqualTo(Node.END);

        state.setHumanApproved(true);
        assertThat(graph.nextNode(Node.HUMAN_APPROVAL, state)).isEqualTo(Node.CREATE_PR);
    }
}
