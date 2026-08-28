package com.sweagent.service;

import com.sweagent.config.AgentProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * One caller must not be able to drain the whole daily model allowance.
 */
class RateLimiterTest {

    private static RateLimiter limiterWithCap(int perHour) {
        AgentProperties properties = new AgentProperties();
        properties.getAgent().setMaxRunsPerHour(perHour);
        return new RateLimiter(properties);
    }

    @Test
    void allowsUpToTheCapThenRefuses() {
        RateLimiter limiter = limiterWithCap(3);

        assertThat(limiter.tryAcquire("user:a").allowed()).isTrue();
        assertThat(limiter.tryAcquire("user:a").allowed()).isTrue();
        assertThat(limiter.tryAcquire("user:a").allowed()).isTrue();

        RateLimiter.Decision refused = limiter.tryAcquire("user:a");
        assertThat(refused.allowed()).isFalse();
        assertThat(refused.used()).isEqualTo(3);
        assertThat(refused.limit()).isEqualTo(3);
    }

    @Test
    @DisplayName("the refusal explains when to try again")
    void refusalMessageIsActionable() {
        RateLimiter limiter = limiterWithCap(1);
        limiter.tryAcquire("user:a");

        String message = limiter.tryAcquire("user:a").message();

        assertThat(message).contains("Rate limit reached");
        assertThat(message).contains("limit 1");
        assertThat(message).contains("Try again in about");
    }

    @Test
    @DisplayName("callers are limited independently")
    void oneCallerCannotExhaustAnother() {
        RateLimiter limiter = limiterWithCap(1);

        assertThat(limiter.tryAcquire("user:a").allowed()).isTrue();
        assertThat(limiter.tryAcquire("user:a").allowed()).isFalse();

        // A different person is unaffected.
        assertThat(limiter.tryAcquire("user:b").allowed()).isTrue();
        assertThat(limiter.tryAcquire("ip:10.0.0.1").allowed()).isTrue();
    }

    @Test
    @DisplayName("a slot is returned when the run could not be created")
    void releaseGivesTheSlotBack() {
        RateLimiter limiter = limiterWithCap(1);

        assertThat(limiter.tryAcquire("user:a").allowed()).isTrue();
        assertThat(limiter.tryAcquire("user:a").allowed()).isFalse();

        // Creating the run threw, so it should not have cost the caller anything.
        limiter.release("user:a");
        assertThat(limiter.tryAcquire("user:a").allowed()).isTrue();
    }

    @Test
    void zeroDisablesTheCap() {
        RateLimiter limiter = limiterWithCap(0);

        for (int i = 0; i < 50; i++) {
            assertThat(limiter.tryAcquire("user:a").allowed()).isTrue();
        }
    }
}
