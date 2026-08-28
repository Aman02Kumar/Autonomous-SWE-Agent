package com.sweagent.api;

import com.sweagent.config.AgentProperties;
import com.sweagent.persistence.UserEntity;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.HandlerInterceptor;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

/**
 * Requires a signed-in user before anything that spends money or writes code.
 *
 * <p>Without this the login system is decoration: the endpoints exist, sessions
 * work, and every request still succeeds unauthenticated. Anyone who found the
 * URL could start agent runs on the operator's API quota and GitHub token.
 *
 * <p>Off by default ({@code swe.auth.required=false}) so local development stays
 * frictionless. Turn it on before exposing the service to anyone else -- the
 * settings endpoint reports which way it is set.
 */
public class AuthInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(AuthInterceptor.class);

    /** Request attribute carrying the resolved user to controllers. */
    public static final String USER_ATTRIBUTE = "swe.currentUser";

    /**
     * Paths that must stay reachable without a session, or nobody could ever
     * log in, and health checks would fail.
     */
    private static final List<String> PUBLIC_PREFIXES = List.of(
            "/api/auth/",     // the login flow itself
            "/actuator/",     // health and metrics probes
            "/h2-console"     // local-only database viewer
    );

    private static final List<String> PUBLIC_EXACT = List.of(
            "/",              // the mode report
            "/api/settings"   // shows what is configured; contains no secrets
    );

    private final SessionResolver sessionResolver;
    private final AgentProperties properties;

    public AuthInterceptor(SessionResolver sessionResolver, AgentProperties properties) {
        this.sessionResolver = sessionResolver;
        this.properties = properties;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response,
                             Object handler) throws Exception {
        // Always attach the user when there is one, even where login is optional,
        // so a run can be attributed and can use that person's own GitHub token.
        Optional<UserEntity> user = sessionResolver.currentUser(request);
        user.ifPresent(u -> request.setAttribute(USER_ATTRIBUTE, u));

        if (!properties.getAuth().isRequired()) {
            return true;
        }

        // Browser preflight checks carry no credentials by design.
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }

        String path = request.getRequestURI();
        if (isPublic(path)) {
            return true;
        }

        if (user.isPresent()) {
            return true;
        }

        log.warn("Rejected unauthenticated {} {}", request.getMethod(), path);
        respondUnauthorised(response);
        return false;
    }

    /** Visible for testing: the allowlist is security-relevant and worth pinning. */
    public static boolean isPublic(String path) {
        if (path == null) {
            return false;
        }
        if (PUBLIC_EXACT.contains(path)) {
            return true;
        }
        return PUBLIC_PREFIXES.stream().anyMatch(path::startsWith);
    }

    private void respondUnauthorised(HttpServletResponse response) throws Exception {
        response.setStatus(HttpStatus.UNAUTHORIZED.value());
        response.setContentType("application/json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("""
                {"error":"authentication_required",\
                "message":"Sign in with GitHub to use this API.",\
                "login_url":"/api/auth/github/login"}""");
    }
}
