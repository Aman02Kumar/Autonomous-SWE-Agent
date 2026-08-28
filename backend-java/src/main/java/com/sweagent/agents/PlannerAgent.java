package com.sweagent.agents;

import com.sweagent.domain.AgentState;
import com.sweagent.domain.Enums.LogLevel;
import com.sweagent.domain.Models.ExecutionPlan;
import com.sweagent.llm.LlmClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Turns an issue into a structured, risk-rated execution plan. */
@Component
public class PlannerAgent {

    private static final Logger log = LoggerFactory.getLogger(PlannerAgent.class);

    private static final String SYSTEM_INSTRUCTION = """
            You are the Planning Agent of an autonomous software engineering system.
            Break the problem into a small number of concrete, verifiable steps.
            Identify the likely source and test files involved, and rate the risk honestly:
            reserve "low" for changes that are genuinely contained.
            """;

    private final LlmClient llmClient;

    public PlannerAgent(LlmClient llmClient) {
        this.llmClient = llmClient;
    }

    public AgentState run(AgentState state) {
        log.info("--- [Planner Agent] Formulating plan for run {} ---", state.getRunId());

        String prompt = """
                Issue Title: %s
                Issue Body: %s
                Additional Instruction: %s

                Repository file tree (truncated):
                %s

                Produce a structured execution plan for resolving this issue.
                """.formatted(
                state.getIssueTitle(),
                state.getIssueBody(),
                state.getUserPrompt() == null ? "none" : state.getUserPrompt(),
                String.join("\n", state.getRepoFileTree().stream().limit(200).toList()));

        ExecutionPlan plan = llmClient.generateStructured(prompt, ExecutionPlan.class, SYSTEM_INSTRUCTION, state.isDemoWorkspace());

        state.setPlan(plan);
        state.setCurrentStep("planner");
        state.setLlmMode(llmClient.mode());
        state.log("Planner Agent",
                "Generated a %d-step plan (risk: %s)".formatted(
                        plan.steps().size(), plan.riskLevel().value().toUpperCase()),
                LogLevel.INFO);
        return state;
    }
}
