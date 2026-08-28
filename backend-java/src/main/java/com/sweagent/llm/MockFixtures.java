package com.sweagent.llm;

import com.sweagent.domain.Enums.RiskLevel;
import com.sweagent.domain.Enums.StepStatus;
import com.sweagent.domain.Models.CodeAnalysis;
import com.sweagent.domain.Models.CodeReview;
import com.sweagent.domain.Models.CoderPatchResponse;
import com.sweagent.domain.Models.DebuggerRemedy;
import com.sweagent.domain.Models.ExecutionPlan;
import com.sweagent.domain.Models.FilePatch;
import com.sweagent.domain.Models.PlanStep;

import java.util.List;
import java.util.Locale;

/**
 * Offline fixtures used when no API key is configured.
 *
 * <p>Nothing here is model inference. Two families:
 * <ul>
 *   <li><b>Demo fixtures</b> hand-written to match {@code sample-target-repo}, so the
 *       bundled expired-JWT walkthrough is reproducible without network access.
 *       They engage only when the prompt clearly refers to that scenario.</li>
 *   <li><b>Generic fixtures</b> for every other prompt: schema-valid but
 *       deliberately non-committal, and they never approve a review.</li>
 * </ul>
 *
 * <p>Every response is tagged mock by the caller and logged at WARN.
 */
public final class MockFixtures {

    private MockFixtures() {
    }

    /**
     * Deliberately does not name a cause. The model may be unconfigured, out of
     * quota, or unreachable; claiming "no API key configured" when the real
     * problem was an exhausted quota sends people to fix the wrong thing.
     */
    public static final String MOCK_STUB =
            "[NO MODEL RESPONSE] Placeholder text, not analysis. The language model was "
                    + "unavailable (missing key, exhausted quota, or unreachable service) - "
                    + "check the server log for the exact cause.";

    private static final List<String> DEMO_MARKERS = List.of(
            "jwt", "expired token", "verify_token", "exp claim", "authentication middleware"
    );

    /**
     * Whether the prompt looks like the bundled walkthrough.
     *
     * <p>Keyword matching alone is NOT sufficient authority to serve demo
     * fixtures: any real repository that mentions JWTs matches these markers.
     * Doing so once wrote a Python {@code src/auth/jwt.py} into a MERN project
     * and approved a failing build 9/10. Callers must also confirm the workspace
     * really is the sample repo -- see {@link #build(Class, String, boolean)}.
     */
    public static boolean isDemoScenario(String prompt) {
        if (prompt == null) {
            return false;
        }
        String lowered = prompt.toLowerCase(Locale.ROOT);
        return DEMO_MARKERS.stream().anyMatch(lowered::contains);
    }

    /**
     * Build a fixture.
     *
     * @param demoWorkspace true only when the run is operating on the bundled
     *                      sample repository. Demo fixtures are scripted to edit
     *                      {@code src/auth/jwt.py}; serving them for any other
     *                      workspace corrupts real code with fabricated patches.
     */
    @SuppressWarnings("unchecked")
    public static <T> T build(Class<T> type, String prompt, boolean demoWorkspace) {
        boolean demo = demoWorkspace && isDemoScenario(prompt);

        if (type == ExecutionPlan.class) {
            return (T) (demo ? demoPlan() : genericPlan());
        }
        if (type == CodeAnalysis.class) {
            return (T) (demo ? demoAnalysis() : genericAnalysis());
        }
        if (type == CodeReview.class) {
            return (T) (demo ? demoReview() : genericReview());
        }
        if (type == CoderPatchResponse.class) {
            return (T) (demo ? demoPatches() : new CoderPatchResponse(List.of()));
        }
        if (type == DebuggerRemedy.class) {
            return (T) (demo ? demoRemedy() : new DebuggerRemedy(MOCK_STUB, List.of()));
        }
        throw new IllegalArgumentException("No mock fixture for " + type.getSimpleName());
    }

    // ------------------------------------------------------------------ demo

    private static ExecutionPlan demoPlan() {
        return new ExecutionPlan(
                "Authentication middleware accepts expired JWT tokens due to missing exp validation.",
                List.of("src/auth/jwt.py", "src/auth/middleware.py", "tests/test_auth.py"),
                List.of(
                        new PlanStep(1, "Inspect JWT decoding & expiration checking in jwt.py",
                                "src/auth/jwt.py", StepStatus.COMPLETED),
                        new PlanStep(2, "Update middleware to reject expired tokens with 401 Unauthorized",
                                "src/auth/middleware.py", StepStatus.COMPLETED),
                        new PlanStep(3, "Add regression test verifying expired token rejection",
                                "tests/test_auth.py", StepStatus.COMPLETED)
                ),
                RiskLevel.LOW
        );
    }

    private static CodeAnalysis demoAnalysis() {
        return new CodeAnalysis(
                "verify_token in src/auth/jwt.py verifies the cryptographic signature but does not "
                        + "validate the exp timestamp claim.",
                List.of("src/auth/jwt.py", "tests/test_auth.py"),
                List.of("verify_token", "test_expired_token_rejected"),
                "def verify_token(token: str, secret: str) only decodes the payload without comparing "
                        + "time.time() against payload.get('exp').",
                "Add an expiration check comparing the current Unix epoch with payload['exp'], "
                        + "raising TokenExpiredError if expired.",
                List.of("Existing tests with hardcoded past timestamps may begin to fail."),
                List.of("test_valid_token_passes", "test_expired_token_fails_with_401",
                        "test_tampered_token_fails")
        );
    }

    private static CodeReview demoReview() {
        return new CodeReview(true, RiskLevel.LOW,
                "Fix validates JWT expiration with no secret leakage and adds regression coverage.",
                List.of(), List.of(), 9, null);
    }

    private static CoderPatchResponse demoPatches() {
        return new CoderPatchResponse(List.of(new FilePatch(
                "src/auth/jwt.py",
                """
                    # BUG: Expired tokens are NOT validated here!
                    # Missing:
                    # if 'exp' in payload and time.time() > payload['exp']:
                    #     raise TokenExpiredError('Token has expired')
                       \s
                    return payload""",
                """
                    # Naive validation attempt (raises ValueError)
                    if 'exp' in payload and time.time() > payload['exp']:
                        raise ValueError('Token has expired')
                    return payload""",
                "Enforce expiration validation on the JWT payload",
                false
        )));
    }

    private static DebuggerRemedy demoRemedy() {
        return new DebuggerRemedy(
                "Expiration validation raised ValueError instead of the domain-specific "
                        + "TokenExpiredError exception.",
                List.of(new FilePatch(
                        "src/auth/jwt.py",
                        """
                            # Naive validation attempt (raises ValueError)
                            if 'exp' in payload and time.time() > payload['exp']:
                                raise ValueError('Token has expired')""",
                        """
                            # Corrected validation raising TokenExpiredError
                            if 'exp' in payload and time.time() > payload['exp']:
                                raise TokenExpiredError('Token has expired')""",
                        "Raise TokenExpiredError so the middleware returns 401 Unauthorized",
                        false
                ))
        );
    }

    // --------------------------------------------------------------- generic

    private static ExecutionPlan genericPlan() {
        return new ExecutionPlan(
                MOCK_STUB,
                List.of(),
                List.of(
                        new PlanStep(1, MOCK_STUB, "unknown", StepStatus.PENDING),
                        new PlanStep(2, "Configure an API key to enable real planning.",
                                "unknown", StepStatus.PENDING)
                ),
                RiskLevel.HIGH
        );
    }

    private static CodeAnalysis genericAnalysis() {
        return new CodeAnalysis(MOCK_STUB, List.of(), List.of(), MOCK_STUB, MOCK_STUB,
                List.of("Mock mode produced no real analysis."), List.of());
    }

    /** Never auto-approve outside the demo scenario. */
    private static CodeReview genericReview() {
        return new CodeReview(false, RiskLevel.HIGH, MOCK_STUB,
                List.of("Review was not performed - running without an LLM."),
                List.of(), 1, "Configure an API key to enable real review.");
    }
}
