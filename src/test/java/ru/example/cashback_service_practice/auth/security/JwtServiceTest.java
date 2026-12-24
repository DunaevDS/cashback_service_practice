package ru.example.cashback_service_practice.auth.security;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ru.example.cashback_service_practice.auth.entity.User;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Модульные тесты генерации и проверки access-токенов {@link JwtService}.
 */
class JwtServiceTest {

    private static final String SECRET = "test-secret-key-for-jwt-tests-0123456789-abcdefghijklmnop";
    private static final Duration TTL = Duration.ofMinutes(15);

    private JwtService jwtService;
    private User user;

    /** Конструктор по умолчанию для JUnit. */
    JwtServiceTest() {
    }

    /** Создаёт сервис с валидным секретом и мок пользователя для генерации токенов. */
    @BeforeEach
    void setUp() {
        jwtService = new JwtService(SECRET, TTL);
        user = mock(User.class);
        when(user.getId()).thenReturn(42L);
        when(user.getUsername()).thenReturn("alice");
        when(user.getRole()).thenReturn("USER");
    }

    /** Проверяет генерацию и обратный разбор токена: id, username, role извлекаются корректно. */
    @Test
    void generatesAndParsesAccessToken() {
        String token = jwtService.generateAccessToken(user);

        Optional<AuthenticatedUser> parsed = jwtService.parseAccessToken(token);

        assertThat(parsed).contains(new AuthenticatedUser(42L, "alice", "USER"));
    }

    /** Проверяет, что TTL access-токена возвращается в секундах и равно 900. */
    @Test
    void returnsAccessTokenTtlSeconds() {
        assertThat(jwtService.accessTokenTtlSeconds()).isEqualTo(900L);
    }

    /** Проверяет, что токен, подписанный другим секретом, отклоняется. */
    @Test
    void rejectsTokenSignedWithDifferentSecret() {
        JwtService other = new JwtService("another-secret-key-for-jwt-tests-0123456789-abcdefghijklmnop", TTL);
        String token = other.generateAccessToken(user);

        assertThat(jwtService.parseAccessToken(token)).isEmpty();
    }

    /** Проверяет, что подменённый (испорченный) токен отклоняется. */
    @Test
    void rejectsTamperedToken() {
        String token = jwtService.generateAccessToken(user);
        String tampered = token.substring(0, token.length() - 2) + "xx";

        assertThat(jwtService.parseAccessToken(tampered)).isEmpty();
    }

    /** Проверяет, что мусорная строка и null отклоняются без исключения. */
    @Test
    void rejectsGarbageToken() {
        assertThat(jwtService.parseAccessToken("not-a-jwt")).isEmpty();
        assertThat(jwtService.parseAccessToken(null)).isEmpty();
        assertThat(jwtService.parseAccessToken("")).isEmpty();
    }

    /** Проверяет, что истёкший токен с корректной подписью отклоняется. */
    @Test
    void rejectsExpiredToken() {
        SecretKey key = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
        Instant past = Instant.now().minus(Duration.ofHours(2));
        String expired = Jwts.builder()
                .subject("alice")
                .claim("uid", 42L)
                .claim("role", "USER")
                .claim("type", "access")
                .issuedAt(Date.from(past))
                .expiration(Date.from(past.plus(Duration.ofMinutes(5))))
                .signWith(key, Jwts.SIG.HS256)
                .compact();

        assertThat(jwtService.parseAccessToken(expired)).isEmpty();
    }

    /** Проверяет, что токен с типом, отличным от access, отклоняется. */
    @Test
    void rejectsTokenWithWrongType() {
        SecretKey key = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
        Instant now = Instant.now();
        String refreshLike = Jwts.builder()
                .subject("alice")
                .claim("uid", 42L)
                .claim("role", "USER")
                .claim("type", "refresh")
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(Duration.ofMinutes(5))))
                .signWith(key, Jwts.SIG.HS256)
                .compact();

        assertThat(jwtService.parseAccessToken(refreshLike)).isEmpty();
    }

    /** Проверяет, что секрет короче 32 байт отклоняется при создании сервиса. */
    @Test
    void rejectsShortSecret() {
        assertThatThrownBy(() -> new JwtService("too-short", TTL))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** Проверяет, что TTL меньше одной секунды отклоняется при создании сервиса. */
    @Test
    void rejectsNonPositiveTtl() {
        assertThatThrownBy(() -> new JwtService(SECRET, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
