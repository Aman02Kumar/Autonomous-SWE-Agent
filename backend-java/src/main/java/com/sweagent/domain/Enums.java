package com.sweagent.domain;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * Wire-format enums. Every constant serialises to the same lowercase string the
 * Python backend and the existing React frontend already use, so the two
 * implementations are drop-in interchangeable behind the same UI.
 */
public final class Enums {

    private Enums() {
    }

    public enum AgentMode {
        ISSUE_RESOLUTION("issue_resolution"),
        TEST_GENERATION("test_generation");

        private final String value;

        AgentMode(String value) {
            this.value = value;
        }

        @JsonValue
        public String value() {
            return value;
        }

        @JsonCreator
        public static AgentMode from(String raw) {
            if (raw == null) {
                return ISSUE_RESOLUTION;
            }
            for (AgentMode mode : values()) {
                if (mode.value.equalsIgnoreCase(raw) || mode.name().equalsIgnoreCase(raw)) {
                    return mode;
                }
            }
            return ISSUE_RESOLUTION;
        }
    }

    public enum RunStatus {
        PENDING("pending"),
        /** Accepted, but waiting for a slot because another run is in progress. */
        QUEUED("queued"),
        RUNNING("running"),
        AWAITING_APPROVAL("awaiting_approval"),
        COMPLETED("completed"),
        FAILED("failed"),
        REJECTED("rejected"),
        /** Stopped on purpose by a person, part-way through. */
        CANCELLED("cancelled");

        private final String value;

        RunStatus(String value) {
            this.value = value;
        }

        @JsonValue
        public String value() {
            return value;
        }

        @JsonCreator
        public static RunStatus from(String raw) {
            if (raw == null) {
                return PENDING;
            }
            for (RunStatus status : values()) {
                if (status.value.equalsIgnoreCase(raw) || status.name().equalsIgnoreCase(raw)) {
                    return status;
                }
            }
            return PENDING;
        }
    }

    public enum RiskLevel {
        LOW("low"), MEDIUM("medium"), HIGH("high");

        private final String value;

        RiskLevel(String value) {
            this.value = value;
        }

        @JsonValue
        public String value() {
            return value;
        }

        @JsonCreator
        public static RiskLevel from(String raw) {
            if (raw == null) {
                return LOW;
            }
            for (RiskLevel level : values()) {
                if (level.value.equalsIgnoreCase(raw) || level.name().equalsIgnoreCase(raw)) {
                    return level;
                }
            }
            return LOW;
        }
    }

    public enum StepStatus {
        PENDING("pending"), IN_PROGRESS("in_progress"), COMPLETED("completed"), FAILED("failed");

        private final String value;

        StepStatus(String value) {
            this.value = value;
        }

        @JsonValue
        public String value() {
            return value;
        }

        @JsonCreator
        public static StepStatus from(String raw) {
            if (raw == null) {
                return PENDING;
            }
            for (StepStatus status : values()) {
                if (status.value.equalsIgnoreCase(raw) || status.name().equalsIgnoreCase(raw)) {
                    return status;
                }
            }
            return PENDING;
        }
    }

    public enum LogLevel {
        INFO("info"), WARNING("warning"), ERROR("error"), SUCCESS("success");

        private final String value;

        LogLevel(String value) {
            this.value = value;
        }

        @JsonValue
        public String value() {
            return value;
        }

        @JsonCreator
        public static LogLevel from(String raw) {
            if (raw == null) {
                return INFO;
            }
            for (LogLevel level : values()) {
                if (level.value.equalsIgnoreCase(raw) || level.name().equalsIgnoreCase(raw)) {
                    return level;
                }
            }
            return INFO;
        }
    }

    /** Which runner actually executed a suite. Never inferred from configuration. */
    public enum SandboxMode {
        DOCKER("docker"), LOCAL("local");

        private final String value;

        SandboxMode(String value) {
            this.value = value;
        }

        @JsonValue
        public String value() {
            return value;
        }

        @JsonCreator
        public static SandboxMode from(String raw) {
            return raw != null && raw.equalsIgnoreCase("docker") ? DOCKER : LOCAL;
        }
    }

    /** Whether a real model answered, or a scripted fixture did. */
    public enum LlmMode {
        LIVE("live"), MOCK("mock");

        private final String value;

        LlmMode(String value) {
            this.value = value;
        }

        @JsonValue
        public String value() {
            return value;
        }
    }
}
