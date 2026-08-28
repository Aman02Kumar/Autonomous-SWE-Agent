package com.sweagent.api;

import com.sweagent.config.AgentProperties;
import com.sweagent.persistence.UserEntity;
import com.sweagent.persistence.UserRepository;
import io.jsonwebtoken.Claims;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * Works out who is making a request.
 *
 * <p>Shared by the login endpoints and the interceptor that guards everything
 * else, so "who is this?" is answered in exactly one place. A session arrives
 * either as a bearer header (API clients) or the httpOnly cookie (the browser).
 */
@Service
public class SessionResolver {

    static final String SESSION_COOKIE = "swe_session";

    private final JwtService jwtService;
    private final UserRepository userRepository;
    private final AgentProperties properties;

    public SessionResolver(JwtService jwtService, UserRepository userRepository,
                           AgentProperties properties) {
        this.jwtService = jwtService;
        this.userRepository = userRepository;
        this.properties = properties;
    }

    /** True when a GitHub OAuth app is configured, so real sign-in is possible. */
    public boolean oauthConfigured() {
        var auth = properties.getAuth();
        return auth.getGithubClientId() != null && !auth.getGithubClientId().isBlank()
                && auth.getGithubClientSecret() != null && !auth.getGithubClientSecret().isBlank();
    }

    /** The signed-in user, or empty when there is no valid session. */
    @Transactional(readOnly = true)
    public Optional<UserEntity> currentUser(HttpServletRequest request) {
        String token = readToken(request);
        if (token == null) {
            return Optional.empty();
        }
        Claims claims = jwtService.parse(token);
        if (claims == null || claims.getSubject() == null) {
            return Optional.empty();
        }
        return userRepository.findById(claims.getSubject());
    }

    /**
     * The GitHub token to act with for this request.
     *
     * <p>Prefers the signed-in user's own OAuth token, so a run pushes to
     * repositories <em>they</em> granted access to. The server-wide token in
     * configuration is only a fallback for single-user local development --
     * relying on it for every caller would let any visitor push using the
     * operator's credentials.
     */
    @Transactional(readOnly = true)
    public String githubTokenFor(HttpServletRequest request) {
        String userToken = currentUser(request)
                .map(UserEntity::getGithubAccessToken)
                .filter(token -> token != null && !token.isBlank())
                .orElse(null);

        if (userToken != null) {
            return userToken;
        }
        String configured = properties.getGithub().getToken();
        return (configured == null || configured.isBlank()) ? null : configured;
    }

    static String readToken(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.startsWith("Bearer ")) {
            return header.substring(7);
        }
        if (request.getCookies() != null) {
            for (var cookie : request.getCookies()) {
                if (SESSION_COOKIE.equals(cookie.getName())) {
                    return cookie.getValue();
                }
            }
        }
        return null;
    }
}
