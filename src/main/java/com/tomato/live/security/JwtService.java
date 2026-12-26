package com.tomato.live.security;

import com.tomato.live.domain.ApiModels.ActorPrincipal;
import com.tomato.live.domain.ApiModels.Role;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Date;

@Service
public class JwtService {
    private final SecretKey key;
    private final long expirationMillis;

    public JwtService(@Value("${app.jwt.secret:}") String configuredSecret,
                      @Value("${app.jwt.expiration:86400000}") long expirationMillis) {
        String secret = configuredSecret == null || configuredSecret.isBlank()
                ? generateEphemeralSecret()
                : configuredSecret;
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.expirationMillis = expirationMillis;
    }

    public String issue(String actorId, Role role) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .subject(actorId)
                .claim("role", role.name())
                .issuedAt(new Date(now))
                .expiration(new Date(now + expirationMillis))
                .signWith(key)
                .compact();
    }

    public ActorPrincipal parse(String token) {
        Claims claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
        return new ActorPrincipal(claims.getSubject(), Role.valueOf(claims.get("role", String.class)));
    }

    private static String generateEphemeralSecret() {
        byte[] secret = new byte[32];
        new SecureRandom().nextBytes(secret);
        return java.util.Base64.getEncoder().encodeToString(secret);
    }
}
