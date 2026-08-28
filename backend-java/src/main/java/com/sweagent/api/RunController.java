package com.sweagent.api;

import com.sweagent.api.Dtos.AgentRunResponse;
import com.sweagent.api.Dtos.ApprovalResponse;
import com.sweagent.api.Dtos.CreateRunRequest;
import com.sweagent.api.Dtos.RejectRunRequest;
import com.sweagent.persistence.AgentRunEntity;
import com.sweagent.persistence.UserEntity;
import com.sweagent.service.RateLimiter;
import com.sweagent.service.RunService;
import com.sweagent.service.RunService.RunOwner;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/runs")
public class RunController {

    private final RunService runService;
    private final RunMapper mapper;
    private final RateLimiter rateLimiter;

    public RunController(RunService runService, RunMapper mapper, RateLimiter rateLimiter) {
        this.runService = runService;
        this.mapper = mapper;
        this.rateLimiter = rateLimiter;
    }

    /** The signed-in user, or null in single-user local development. */
    private UserEntity currentUser(HttpServletRequest request) {
        return (UserEntity) request.getAttribute(AuthInterceptor.USER_ATTRIBUTE);
    }

    private String currentUserId(HttpServletRequest request) {
        UserEntity user = currentUser(request);
        return user == null ? null : user.getId();
    }

    /** Rate limits key on the user, falling back to the caller's address. */
    private String rateLimitKey(HttpServletRequest request) {
        String userId = currentUserId(request);
        return userId != null ? "user:" + userId : "ip:" + request.getRemoteAddr();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AgentRunResponse create(@Valid @RequestBody CreateRunRequest request,
                                   HttpServletRequest httpRequest) {
        String limitKey = rateLimitKey(httpRequest);
        RateLimiter.Decision decision = rateLimiter.tryAcquire(limitKey);
        if (!decision.allowed()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, decision.message());
        }

        // Attribute the run to whoever started it, and let it act with their own
        // GitHub token rather than the operator's.
        UserEntity user = currentUser(httpRequest);
        RunOwner owner = user == null
                ? RunOwner.anonymous()
                : new RunOwner(user.getId(), user.getGithubAccessToken());

        AgentRunEntity run;
        try {
            run = runService.createRun(
                    request.repoName(), request.issueTitle(), request.issueBody(),
                    request.issueId(), request.mode(), request.userPrompt(),
                    request.repoUrl(), request.baseBranch(), owner);
        } catch (RuntimeException e) {
            // The run never existed, so it should not count against the caller.
            rateLimiter.release(limitKey);
            throw e;
        }

        // Queued, then run on a virtual thread; the client gets the id immediately.
        runService.executeAsync(run.getId());
        return mapper.toResponse(run);
    }

    @GetMapping
    public List<AgentRunResponse> list(
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset,
            HttpServletRequest request) {
        // Scoped to the signed-in user: without this everyone sees everyone
        // else's repositories, diffs and test output.
        return runService.listRuns(currentUserId(request),
                        Math.clamp(limit, 1, 200), Math.max(0, offset))
                .stream().map(mapper::toResponse).toList();
    }

    @GetMapping("/{runId}")
    public AgentRunResponse get(@PathVariable String runId, HttpServletRequest request) {
        return runService.findRunFor(runId, currentUserId(request))
                .map(mapper::toResponse)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Run not found"));
    }

    @PostMapping("/{runId}/approve")
    public ApprovalResponse approve(@PathVariable String runId, HttpServletRequest request) {
        requireOwnership(runId, request);
        try {
            AgentRunEntity run = runService.approve(runId);
            return new ApprovalResponse(run.getStatus(), run.getPrUrl(), run.getPrNumber(), run.getError());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, e.getMessage());
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "Pull request creation failed: " + e.getMessage());
        }
    }

    @PostMapping("/{runId}/reject")
    public AgentRunResponse reject(@PathVariable String runId,
                                   @RequestBody(required = false) RejectRunRequest body,
                                   HttpServletRequest request) {
        requireOwnership(runId, request);
        String reason = body == null ? "" : body.reason();
        return mapper.toResponse(runService.reject(runId, reason));
    }

    /** Ask a running agent to stop at the next safe point. */
    @PostMapping("/{runId}/cancel")
    public Map<String, Object> cancel(@PathVariable String runId, HttpServletRequest request) {
        requireOwnership(runId, request);

        boolean accepted = runService.requestCancel(runId);
        if (!accepted) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This run has already finished, so there is nothing to cancel.");
        }
        return Map.of(
                "status", "cancelling",
                "run_id", runId,
                "message", "The run will stop after the current step finishes.");
    }

    @PostMapping("/{runId}/retry")
    public ResponseEntity<AgentRunResponse> retry(@PathVariable String runId,
                                                  HttpServletRequest request) {
        AgentRunEntity run = requireOwnership(runId, request);

        String limitKey = rateLimitKey(request);
        RateLimiter.Decision decision = rateLimiter.tryAcquire(limitKey);
        if (!decision.allowed()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, decision.message());
        }

        runService.executeAsync(runId);
        return ResponseEntity.accepted().body(mapper.toResponse(run));
    }

    /**
     * 404 rather than 403 for someone else's run: a distinct error would confirm
     * the id exists, which is a small leak in itself.
     */
    private AgentRunEntity requireOwnership(String runId, HttpServletRequest request) {
        return runService.findRunFor(runId, currentUserId(request))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Run not found"));
    }
}
