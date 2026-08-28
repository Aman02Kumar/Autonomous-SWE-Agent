package com.sweagent.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.sweagent.config.AgentProperties;
import com.sweagent.persistence.UserEntity;
import com.sweagent.persistence.UserRepository;
import io.jsonwebtoken.Claims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * GitHub OAuth authorization-code flow plus a session JWT.
 *
 * <p>When a client id and secret are configured this performs a real OAuth
 * handshake. Without them the endpoints report {@code mode: "dev-stub"} and
 * return a clearly-labelled local identity, so the UI works offline without
 * pretending anyone signed in.
 */
@Controller
@RequestMapping("/api/auth")
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    private static final String AUTHORIZE_URL = "https://github.com/login/oauth/authorize";
    private static final String TOKEN_URL = "https://github.com/login/oauth/access_token";
    private static final String USER_URL = "https://api.github.com/user";
    private static final String SESSION_COOKIE = "swe_session";
    private static final Duration STATE_TTL = Duration.ofMinutes(10);

    /**
     * read:user identifies the person; repo lets their runs push branches and
     * open pull requests on repositories they can already write to.
     */
    static final String GITHUB_SCOPES = "read:user repo";

    /** Short-lived CSRF state values for in-flight handshakes. */
    private final Map<String, Instant> pendingStates = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();

    private final AgentProperties properties;
    private final UserRepository userRepository;
    private final JwtService jwtService;
    private final RestClient restClient = RestClient.create();

    public AuthController(AgentProperties properties, UserRepository userRepository,
                          JwtService jwtService) {
        this.properties = properties;
        this.userRepository = userRepository;
        this.jwtService = jwtService;
    }

    private boolean oauthConfigured() {
        var auth = properties.getAuth();
        return auth.getGithubClientId() != null && !auth.getGithubClientId().isBlank()
                && auth.getGithubClientSecret() != null && !auth.getGithubClientSecret().isBlank();
    }

    @GetMapping("/status")
    @ResponseBody
    public Map<String, Object> status() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("oauth_configured", oauthConfigured());
        body.put("mode", oauthConfigured() ? "oauth" : "dev-stub");
        body.put("login_url", oauthConfigured() ? "/api/auth/github/login" : null);
        return body;
    }

    @GetMapping("/github/login")
    public ResponseEntity<Void> login() {
        if (!oauthConfigured()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "GitHub OAuth is not configured. Set swe.auth.github-client-id and "
                            + "github-client-secret, or use the dev-stub identity at /api/auth/me.");
        }
        pruneStates();

        byte[] buffer = new byte[24];
        random.nextBytes(buffer);
        String state = Base64.getUrlEncoder().withoutPadding().encodeToString(buffer);
        pendingStates.put(state, Instant.now());

        // encode(), not build(true): build(true) asserts the values are already
        // percent-encoded, and the space in "read:user repo" is not.
        URI target = UriComponentsBuilder.fromUriString(AUTHORIZE_URL)
                .queryParam("client_id", properties.getAuth().getGithubClientId())
                .queryParam("redirect_uri", properties.getAuth().getGithubRedirectUri())
                .queryParam("scope", GITHUB_SCOPES)
                .queryParam("state", state)
                .encode()
                .build()
                .toUri();

        return ResponseEntity.status(HttpStatus.FOUND).location(target).build();
    }

    @GetMapping("/github/callback")
    @Transactional
    public ResponseEntity<Void> callback(@RequestParam String code, @RequestParam String state) {
        if (!oauthConfigured()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "GitHub OAuth is not configured.");
        }
        pruneStates();
        // Consume the state exactly once; a replayed or unknown value is a CSRF signal.
        if (pendingStates.remove(state) == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Invalid or expired OAuth state (possible CSRF).");
        }

        String accessToken = exchangeCodeForToken(code);
        JsonNode githubUser = fetchGithubUser(accessToken);

        long githubId = githubUser.path("id").asLong();
        UserEntity user = userRepository.findByGithubId(githubId).orElseGet(() -> {
            UserEntity created = new UserEntity();
            created.setId("usr_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10));
            created.setGithubId(githubId);
            return created;
        });
        user.setUsername(text(githubUser, "login"));
        user.setName(text(githubUser, "name"));
        user.setEmail(text(githubUser, "email"));
        user.setAvatarUrl(text(githubUser, "avatar_url"));
        user.setGithubAccessToken(accessToken);
        userRepository.save(user);

        String jwt = jwtService.createToken(user.getId(), Map.of("username",
                user.getUsername() == null ? "" : user.getUsername()));

        // httpOnly cookie rather than a query parameter, so the token never lands
        // in browser history, server logs, or a Referer header.
        ResponseCookie cookie = ResponseCookie.from(SESSION_COOKIE, jwt)
                .httpOnly(true)
                .secure(properties.getAuth().isCookieSecure())
                .sameSite("Lax")
                .path("/")
                .maxAge(jwtService.expirySeconds())
                .build();

        String redirectTo = properties.getCorsOrigins().isEmpty()
                ? "/" : properties.getCorsOrigins().get(0);

        return ResponseEntity.status(HttpStatus.FOUND)
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .location(URI.create(redirectTo))
                .build();
    }

    private String exchangeCodeForToken(String code) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", properties.getAuth().getGithubClientId());
        form.add("client_secret", properties.getAuth().getGithubClientSecret());
        form.add("code", code);
        form.add("redirect_uri", properties.getAuth().getGithubRedirectUri());

        try {
            JsonNode response = restClient.post()
                    .uri(TOKEN_URL)
                    .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(JsonNode.class);

            String token = response == null ? null : response.path("access_token").asText(null);
            if (token == null || token.isBlank()) {
                String detail = response == null ? "empty response"
                        : response.path("error_description").asText("unknown error");
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                        "GitHub did not return an access token: " + detail);
            }
            return token;
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "Could not reach GitHub to exchange the code: " + e.getMessage());
        }
    }

    private JsonNode fetchGithubUser(String accessToken) {
        try {
            return restClient.get()
                    .uri(USER_URL)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                    .header(HttpHeaders.ACCEPT, "application/vnd.github+json")
                    .retrieve()
                    .body(JsonNode.class);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "Could not fetch the GitHub profile: " + e.getMessage());
        }
    }

    @GetMapping("/me")
    @ResponseBody
    @Transactional(readOnly = true)
    public Map<String, Object> me(HttpServletRequest request) {
        String token = bearerToken(request);
        if (token == null) {
            token = cookieValue(request);
        }

        if (token == null) {
            if (oauthConfigured()) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                        "Not authenticated. Visit /api/auth/github/login.");
            }
            return devStubUser();
        }

        Claims claims = jwtService.parse(token);
        if (claims == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                    "Invalid or expired session token.");
        }

        UserEntity user = userRepository.findById(claims.getSubject()).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User no longer exists"));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", user.getId());
        body.put("username", user.getUsername());
        body.put("name", user.getName());
        body.put("email", user.getEmail());
        body.put("avatar_url", user.getAvatarUrl());
        body.put("mode", "oauth");
        return body;
    }

    @PostMapping("/logout")
    @ResponseBody
    public Map<String, Object> logout(HttpServletResponse response) {
        ResponseCookie cleared = ResponseCookie.from(SESSION_COOKIE, "")
                .httpOnly(true)
                .secure(properties.getAuth().isCookieSecure())
                .sameSite("Lax")
                .path("/")
                .maxAge(0)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cleared.toString());
        return Map.of("status", "logged_out");
    }

    /** A labelled placeholder identity, never presented as a real sign-in. */
    private Map<String, Object> devStubUser() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", "usr_dev_local");
        body.put("username", "local-developer");
        body.put("name", "Local Developer");
        body.put("email", null);
        body.put("avatar_url", null);
        body.put("mode", "dev-stub");
        return body;
    }

    private void pruneStates() {
        Instant cutoff = Instant.now().minus(STATE_TTL);
        pendingStates.entrySet().removeIf(entry -> entry.getValue().isBefore(cutoff));
    }

    private static String bearerToken(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        return (header != null && header.startsWith("Bearer ")) ? header.substring(7) : null;
    }

    private static String cookieValue(HttpServletRequest request) {
        if (request.getCookies() == null) {
            return null;
        }
        for (var cookie : request.getCookies()) {
            if (SESSION_COOKIE.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isNull() || value.isMissingNode() ? null : value.asText();
    }
}
