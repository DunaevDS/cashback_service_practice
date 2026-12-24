package ru.example.cashback_service_practice.auth.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/**
 * Выпускает, расходует и отзывает refresh-токены в Redis.
 *
 * <p>Решение: access — короткий JWT (15 минут), refresh — непрозрачная случайная строка (7 дней),
 * которая хранится в Redis. В Redis пишется только SHA-256-хеш токена с TTL, поэтому утечка
 * дампа не раскрывает токены. Ротация через атомарный GETDEL делает токен одноразовым, logout
 * удаляет ключ только владельца. Компромисс: access-токен не отзывается до истечения TTL, а при
 * потере Redis активные refresh-сессии пропадают.</p>
 */
@Service
public class RefreshTokenService {

    private static final String KEY_PREFIX = "auth:refresh:";
    private static final int TOKEN_BYTES = 32;
    private static final int ENCODED_TOKEN_LENGTH = 43;
    private static final Base64.Encoder TOKEN_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final DefaultRedisScript<Long> REVOKE_SCRIPT = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                return redis.call('DEL', KEYS[1])
            end
            return 0
            """, Long.class);

    private final StringRedisTemplate redis;
    private final Duration refreshTtl;
    private final SecureRandom random = new SecureRandom();

    /** Подключает Redis и задаёт срок действия refresh-токенов. */
    public RefreshTokenService(StringRedisTemplate redis,
                               @Value("${cashback.security.refresh-token-ttl}") Duration refreshTtl) {
        if (refreshTtl.compareTo(Duration.ofMillis(1)) < 0) {
            throw new IllegalArgumentException("Refresh token TTL must be at least one millisecond");
        }
        this.redis = redis;
        this.refreshTtl = refreshTtl;
    }

    /** Выпускает случайный токен и сохраняет в Redis только его хеш с владельцем и TTL. */
    public String issue(Long userId) {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        String token = TOKEN_ENCODER.encodeToString(bytes);
        redis.opsForValue().set(keyFor(token), String.valueOf(userId), refreshTtl);
        return token;
    }

    /** Атомарно расходует токен и возвращает идентификатор его владельца. */
    public Optional<Long> consume(String token) {
        if (!isValidTokenFormat(token)) {
            return Optional.empty();
        }
        String userId = redis.opsForValue().getAndDelete(keyFor(token));
        if (userId == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(Long.valueOf(userId));
        } catch (NumberFormatException exception) {
            return Optional.empty();
        }
    }

    /** Атомарно отзывает токен, только если он принадлежит указанному пользователю. */
    public void revoke(String token, Long expectedUserId) {
        if (expectedUserId != null && isValidTokenFormat(token)) {
            redis.execute(REVOKE_SCRIPT, List.of(keyFor(token)), expectedUserId.toString());
        }
    }

    /** Возвращает срок действия refresh-токена. */
    public Duration refreshTtl() {
        return refreshTtl;
    }

    /** Проверяет длину и каноническое представление Base64 URL без паддинга. */
    private boolean isValidTokenFormat(String token) {
        if (token == null || token.length() != ENCODED_TOKEN_LENGTH) {
            return false;
        }
        try {
            byte[] decoded = Base64.getUrlDecoder().decode(token);
            return decoded.length == TOKEN_BYTES && TOKEN_ENCODER.encodeToString(decoded).equals(token);
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    /** Формирует ключ Redis из SHA-256-хеша токена в шестнадцатеричном виде. */
    private String keyFor(String token) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return KEY_PREFIX + HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
