package com.sweagent.api;

import com.sweagent.config.AgentProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.Map;

/** Issues and validates the session JWT handed out after GitHub OAuth. */
@Service
public class JwtService {

    private static final Logger log = LoggerFactory.getLogger(JwtService.class);
    private static final int MIN_SECRET_BYTES = 32;

    private final SecretKey key;
    private final long expiryMinutes;

    public JwtService(AgentProperties properties) {
        String secret = properties.getAuth().getSecretKey();
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);

        if (bytes.length < MIN_SECRET_BYTES) {
            // HS256 requires a 256-bit key. Rather than silently weakening it,
            // refuse to start unless the deployment is explicitly non-production.
            if (properties.getAuth().isAllowWeakSecret()) {
                log.warn("Auth secret is only {} bytes. Padding it for local development. "
                        + "NEVER do this in production.", bytes.length);
                byte[] padded = new byte[MIN_SECRET_BYTES];
                for (int i = 0; i < MIN_SECRET_BYTES; i++) {
                    padded[i] = bytes[i % bytes.length];
                }
                bytes = padded;
            } else {
                throw new IllegalStateException(
                        "swe.auth.secret-key must be at least " + MIN_SECRET_BYTES
                                + " bytes for HS256. Generate one with: openssl rand -base64 48");
            }
        }

        this.key = Keys.hmacShaKeyFor(bytes);
        this.expiryMinutes = properties.getAuth().getTokenExpiryMinutes();
    }

    public String createToken(String subject, Map<String, Object> extraClaims) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(subject)
                .claims(extraClaims == null ? Map.of() : extraClaims)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(expiryMinutes * 60)))
                .signWith(key)
                .compact();
    }

    /** Returns the claims, or null when the token is missing, invalid or expired. */
    public Claims parse(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        try {
            return Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
        } catch (Exception e) {
            log.debug("Rejected a session token: {}", e.getMessage());
            return null;
        }
    }

    public long expirySeconds() {
        return expiryMinutes * 60;
    }
}
