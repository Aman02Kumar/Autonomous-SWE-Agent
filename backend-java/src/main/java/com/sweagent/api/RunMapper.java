package com.sweagent.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sweagent.api.Dtos.AgentRunResponse;
import com.sweagent.persistence.AgentRunEntity;
import org.springframework.stereotype.Component;

/**
 * Entity to DTO conversion.
 *
 * <p>Stored JSON columns are re-emitted as parsed trees rather than escaped
 * strings, and a column that is null or unparseable degrades to an empty node.
 * That matters: one malformed legacy row must never fail the whole collection
 * response.
 */
@Component
public class RunMapper {

    private final ObjectMapper objectMapper;

    public RunMapper(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public AgentRunResponse toResponse(AgentRunEntity entity) {
        return new AgentRunResponse(
                entity.getId(),
                entity.getRepositoryId(),
                entity.getRepoName(),
                entity.getRepoUrl(),
                orDefault(entity.getMode(), "issue_resolution"),
                orDefault(entity.getStatus(), "pending"),
                orDefault(entity.getCurrentStep(), "pending"),

                entity.getIssueId(),
                orDefault(entity.getIssueTitle(), ""),
                orDefault(entity.getIssueBody(), ""),
                entity.getUserPrompt(),

                orDefault(entity.getBaseBranch(), "main"),
                orDefault(entity.getWorkingBranch(), ""),
                orDefault(entity.getWorkspacePath(), ""),

                parseObject(entity.getPlanJson()),
                parseObject(entity.getAnalysisJson()),
                orDefault(entity.getGitDiff(), ""),
                parseArray(entity.getTestResultsJson()),
                parseObject(entity.getReviewJson()),

                entity.getDebugAttempts(),
                entity.getReviewAttempts(),
                entity.isHumanApproved(),
                entity.getPrUrl(),
                entity.getPrNumber(),

                orDefault(entity.getLlmMode(), "mock"),
                orDefault(entity.getSandboxMode(), "local"),
                entity.getError(),

                parseArray(entity.getLogsJson()),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }

    private static String orDefault(String value, String fallback) {
        return value == null ? fallback : value;
    }

    private JsonNode parseObject(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }

    private JsonNode parseArray(String json) {
        if (json == null || json.isBlank()) {
            return objectMapper.createArrayNode();
        }
        try {
            JsonNode node = objectMapper.readTree(json);
            return node.isArray() ? node : objectMapper.createArrayNode();
        } catch (Exception e) {
            return objectMapper.createArrayNode();
        }
    }
}
