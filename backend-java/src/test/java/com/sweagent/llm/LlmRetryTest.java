package com.sweagent.llm;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A transient overload must be retried, never silently converted into a scripted
 * fixture. This distinction is the difference between "slow" and "fabricated".
 */
class LlmRetryTest {

    @Test
    @DisplayName("503 and 429 are retryable")
    void transientErrorsAreRetried() {
        assertThat(LlmClient.isTransient(new IllegalStateException(
                "503 UNAVAILABLE: This model is currently experiencing high demand"))).isTrue();
        assertThat(LlmClient.isTransient(new IllegalStateException(
                "429 rate limit reached, try again"))).isTrue();
        assertThat(LlmClient.isTransient(new IOException("connection timeout"))).isTrue();
        assertThat(LlmClient.isTransient(new IllegalStateException("502 Bad Gateway"))).isTrue();
    }

    @Test
    @DisplayName("an exhausted quota is NOT retryable - waiting cannot fix it")
    void quotaExhaustionIsNotRetried() {
        assertThat(LlmClient.isTransient(new IllegalStateException(
                "429 RESOURCE_EXHAUSTED: You exceeded your current quota, "
                        + "limit: 20, model: gemini-3.7-flash"))).isFalse();
    }

    @Test
    void hardErrorsAreNotRetried() {
        assertThat(LlmClient.isTransient(new IllegalStateException(
                "404 NOT_FOUND: This model is no longer available to new users"))).isFalse();
        assertThat(LlmClient.isTransient(new IllegalStateException(
                "400 INVALID_ARGUMENT: API key not valid"))).isFalse();
    }

    @Test
    void stripsMarkdownFences() {
        assertThat(LlmClient.stripFences("```json\n{\"a\":1}\n```")).isEqualTo("{\"a\":1}");
        assertThat(LlmClient.stripFences("{\"a\":1}")).isEqualTo("{\"a\":1}");
    }
}
