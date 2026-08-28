package com.sweagent.service;

import com.sweagent.config.AgentProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Caps how many runs one caller may start per hour.
 *
 * <p>A single agent run costs several model calls, and the free Gemini tier
 * allows only 20 per day. Without a cap one person -- or one accidental
 * double-click -- drains the whole allowance and the service stops working for
 * everyone else.
 *
 * <p>Counts are kept in memory, so each instance limits independently. That is
 * imprecise across a cluster but fails in the safe direction (the effective
 * limit is per-instance, never unlimited), and it needs no extra infrastructure.
 */
@Service
public class RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);
    private static final Duration WINDOW = Duration.ofHours(1);

    /** Timestamps of recent runs, newest last, keyed by caller. */
    private final Map<String, Deque<Instant>> history = new ConcurrentHashMap<>();

    private final AgentProperties properties;

    public RateLimiter(AgentProperties properties) {
        this.properties = properties;
    }

    public record Decision(boolean allowed, int used, int limit, Duration retryAfter) {
        public String message() {
            if (allowed) {
                return "allowed";
            }
            long minutes = Math.max(1, retryAfter.toMinutes());
            return "Rate limit reached: %d runs in the last hour (limit %d). Try again in about %d minute%s."
                    .formatted(used, limit, minutes, minutes == 1 ? "" : "s");
        }
    }

    /**
     * Record an attempt and say whether it may proceed.
     *
     * @param callerKey the user id, or an IP address when nobody is signed in
     */
    public synchronized Decision tryAcquire(String callerKey) {
        int limit = properties.getAgent().getMaxRunsPerHour();
        if (limit <= 0) {
            return new Decision(true, 0, limit, Duration.ZERO);
        }

        Instant now = Instant.now();
        Instant cutoff = now.minus(WINDOW);
        Deque<Instant> attempts = history.computeIfAbsent(callerKey, key -> new ArrayDeque<>());

        // Drop everything that has aged out of the window.
        while (!attempts.isEmpty() && attempts.peekFirst().isBefore(cutoff)) {
            attempts.pollFirst();
        }

        if (attempts.size() >= limit) {
            Instant oldest = attempts.peekFirst();
            Duration retryAfter = Duration.between(now, oldest.plus(WINDOW));
            log.warn("Rate limit hit for {}: {} runs in the last hour (limit {})",
                    callerKey, attempts.size(), limit);
            return new Decision(false, attempts.size(), limit,
                    retryAfter.isNegative() ? Duration.ZERO : retryAfter);
        }

        attempts.addLast(now);
        return new Decision(true, attempts.size(), limit, Duration.ZERO);
    }

    /** Give a slot back when a run could not actually be created. */
    public synchronized void release(String callerKey) {
        Deque<Instant> attempts = history.get(callerKey);
        if (attempts != null && !attempts.isEmpty()) {
            attempts.pollLast();
        }
    }
}
