package ru.example.cashback_service_practice.auth.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import ru.example.cashback_service_practice.auth.entity.User;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;

/**
 * Подписывает и проверяет access-токены.
 *
 * <p>Решение: stateless HS256 JWT на 15 минут без blacklist в Redis — проверка не требует
 * хранилища на каждый запрос. Отзыв сессии обеспечивает refresh-токен в Redis. Секрет должен
 * быть не короче 32 байт и задаваться извне в production; токены и пароли не логируются.</p>
 */
@Service
public class JwtService {

    private final SecretKey key;
    private final JwtParser parser;
    private final Duration accessTokenTtl;

    /** Загружает ключ подписи и срок действия токена. */
    public JwtService(@Value("${cashback.security.jwt-secret}") String jwtSecret,
                      @Value("${cashback.security.access-token-ttl}") Duration accessTokenTtl) {
        if (accessTokenTtl.compareTo(Duration.ofSeconds(1)) < 0) {
            throw new IllegalArgumentException("Access token TTL must be at least one second");
        }
        byte[] secretBytes = jwtSecret.getBytes(StandardCharsets.UTF_8);
        if (secretBytes.length < 32) {
            throw new IllegalArgumentException("JWT secret must be at least 32 bytes");
        }
        this.key = Keys.hmacShaKeyFor(secretBytes);
        this.parser = Jwts.parser().verifyWith(key).require("type", "access").build();
        this.accessTokenTtl = accessTokenTtl;
    }

    /** Выпускает подписанный HS256 access-токен для пользователя. */
    public String generateAccessToken(User user) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(user.getUsername())
                .claim("uid", user.getId())
                .claim("role", user.getRole())
                .claim("type", "access")
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(accessTokenTtl)))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    /** Проверяет подпись, срок действия, тип и обязательные поля access-токена. */
    public Optional<AuthenticatedUser> parseAccessToken(String token) {
        try {
            Jws<Claims> jwt = parser.parseSignedClaims(token);
            Claims claims = jwt.getPayload();
            String username = claims.getSubject();
            Long userId = claims.get("uid", Long.class);
            String role = claims.get("role", String.class);
            Date expiration = claims.getExpiration();
            if (!Jwts.SIG.HS256.getId().equals(jwt.getHeader().getAlgorithm())
                    || expiration == null || !expiration.toInstant().isAfter(Instant.now())
                    || claims.getIssuedAt() == null
                    || userId == null || userId <= 0 || username == null || username.isBlank()
                    || role == null || role.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(new AuthenticatedUser(userId, username, role));
        } catch (JwtException | IllegalArgumentException exception) {
            return Optional.empty();
        }
    }

    /** Возвращает срок действия access-токена в секундах. */
    public long accessTokenTtlSeconds() {
        return accessTokenTtl.toSeconds();
    }
}
