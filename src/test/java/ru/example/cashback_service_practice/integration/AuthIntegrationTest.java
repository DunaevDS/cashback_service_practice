package ru.example.cashback_service_practice.integration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import ru.example.cashback_service_practice.auth.dto.AuthErrorResponse;
import ru.example.cashback_service_practice.auth.dto.LoginRequest;
import ru.example.cashback_service_practice.auth.dto.LogoutRequest;
import ru.example.cashback_service_practice.auth.dto.MeResponse;
import ru.example.cashback_service_practice.auth.dto.RefreshRequest;
import ru.example.cashback_service_practice.auth.dto.RegisterRequest;
import ru.example.cashback_service_practice.auth.dto.TokenResponse;
import ru.example.cashback_service_practice.cashback.rules.RuleResponse;
import ru.example.cashback_service_practice.support.AbstractIntegrationTest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Интеграционные тесты аутентификации, авторизации, refresh-токенов и аудита через HTTP и реальные PostgreSQL/Redis.
 */
class AuthIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private org.springframework.boot.test.web.client.TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private StringRedisTemplate redis;

    /** Конструктор по умолчанию для JUnit. */
    AuthIntegrationTest() {
    }

    /** Проверяет регистрацию (201, токены, /me, хеш пароля) и конфликт при повторной регистрации (409). */
    @Test
    void registerReturnsTokensAndRejectsDuplicate() {
        String username = uniqueUsername("auth_reg");
        String password = "password123";

        ResponseEntity<TokenResponse> registered = rest.postForEntity("/register",
                new RegisterRequest(username, password), TokenResponse.class);

        assertThat(registered.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        TokenResponse tokens = registered.getBody();
        assertThat(tokens).isNotNull();
        assertThat(tokens.accessToken()).isNotBlank();
        assertThat(tokens.refreshToken()).isNotBlank().hasSize(43);
        assertThat(tokens.tokenType()).isEqualTo("Bearer");
        assertThat(tokens.expiresInSeconds()).isEqualTo(900L);

        ResponseEntity<MeResponse> me = rest.exchange("/me", HttpMethod.GET,
                new HttpEntity<>(bearerHeaders(tokens.accessToken())), MeResponse.class);
        assertThat(me.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(me.getBody()).isNotNull();
        assertThat(me.getBody().id()).isPositive();
        assertThat(me.getBody().username()).isEqualTo(username);
        assertThat(me.getBody().role()).isEqualTo("USER");
        assertThat(me.getBody().balance()).isEqualByComparingTo("0.00");
        assertThat(me.getBody().createdAt()).isNotNull();

        String passwordHash = jdbc.queryForObject(
                "SELECT password_hash FROM users WHERE username = ?", String.class, username);
        assertThat(passwordHash).startsWith("$2").isNotEqualTo(password);

        ResponseEntity<AuthErrorResponse> duplicate = rest.postForEntity("/register",
                new RegisterRequest(username, password), AuthErrorResponse.class);
        assertThat(duplicate.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(duplicate.getBody()).isNotNull();
        assertThat(duplicate.getBody().status()).isEqualTo(409);
    }

    /** Проверяет, что алиас /api/auth/register работает так же, как /register. */
    @Test
    void apiAuthAliasRegisterWorks() {
        String username = uniqueUsername("auth_alias");

        ResponseEntity<TokenResponse> response = rest.postForEntity("/api/auth/register",
                new RegisterRequest(username, "password123"), TokenResponse.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().accessToken()).isNotBlank();
    }

    /** Проверяет валидацию входных данных регистрации и граничные значения длины пароля/username. */
    @Test
    void registerRejectsInvalidPayload() {
        assertThat(rest.postForEntity("/register", new RegisterRequest("ab", "password123"),
                AuthErrorResponse.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(rest.postForEntity("/register", new RegisterRequest(uniqueUsername("u"), "short"),
                AuthErrorResponse.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(rest.postForEntity("/register", new RegisterRequest("bad user!", "password123"),
                AuthErrorResponse.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(rest.postForEntity("/register", new RegisterRequest(uniqueUsername("u"), "p".repeat(73)),
                AuthErrorResponse.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        HttpHeaders jsonHeaders = new HttpHeaders();
        jsonHeaders.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<AuthErrorResponse> malformed = rest.postForEntity("/register",
                new HttpEntity<>("{broken", jsonHeaders), AuthErrorResponse.class);
        assertThat(malformed.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        String username72 = uniqueUsername("max72");
        ResponseEntity<TokenResponse> boundary = rest.postForEntity("/register",
                new RegisterRequest(username72, "p".repeat(72)), TokenResponse.class);
        assertThat(boundary.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }

    /** Проверяет, что /me без токена или с некорректным Bearer-токеном возвращает 401 в JSON-формате. */
    @Test
    void meRequiresValidAccessToken() {
        ResponseEntity<AuthErrorResponse> anonymous = rest.getForEntity("/me", AuthErrorResponse.class);
        assertThat(anonymous.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(anonymous.getBody()).isNotNull();
        assertThat(anonymous.getBody().status()).isEqualTo(401);

        HttpHeaders garbage = new HttpHeaders();
        garbage.setBearerAuth("not-a-jwt");
        assertThat(rest.exchange("/me", HttpMethod.GET, new HttpEntity<>(garbage), String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);

        HttpHeaders basic = new HttpHeaders();
        basic.setBasicAuth("alice", "secret");
        assertThat(rest.exchange("/me", HttpMethod.GET, new HttpEntity<>(basic), String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    /** Проверяет успешный и неуспешный логин и запись событий аудита (включая LOGIN_FAILED при 401 через REQUIRES_NEW). */
    @Test
    void loginSuccessAndFailureAreAudited() {
        String username = uniqueUsername("auth_login");
        String password = "password123";
        registerUser(username, password);

        Integer registeredAudit = jdbc.queryForObject(
                "SELECT count(*) FROM audit_log WHERE event_type = 'USER_REGISTERED' AND username = ?",
                Integer.class, username);
        assertThat(registeredAudit).isEqualTo(1);

        ResponseEntity<AuthErrorResponse> wrongPassword = rest.postForEntity("/login",
                new LoginRequest(username, "wrong-password"), AuthErrorResponse.class);
        assertThat(wrongPassword.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(wrongPassword.getBody()).isNotNull();
        assertThat(wrongPassword.getBody().message()).isEqualTo("Invalid username or password");

        Integer failedAudit = jdbc.queryForObject(
                "SELECT count(*) FROM audit_log WHERE event_type = 'LOGIN_FAILED' AND username = ?",
                Integer.class, username);
        assertThat(failedAudit).isEqualTo(1);

        ResponseEntity<TokenResponse> success = rest.postForEntity("/login",
                new LoginRequest(username, password), TokenResponse.class);
        assertThat(success.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(success.getBody()).isNotNull();
        assertThat(success.getBody().tokenType()).isEqualTo("Bearer");
        assertThat(success.getBody().expiresInSeconds()).isEqualTo(900L);

        Integer successAudit = jdbc.queryForObject(
                "SELECT count(*) FROM audit_log WHERE event_type = 'LOGIN_SUCCESS' AND username = ?",
                Integer.class, username);
        assertThat(successAudit).isEqualTo(1);

        String unknownUsername = uniqueUsername("auth_unknown");
        ResponseEntity<AuthErrorResponse> unknown = rest.postForEntity("/login",
                new LoginRequest(unknownUsername, "password123"), AuthErrorResponse.class);
        assertThat(unknown.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        Integer unknownFailedAudit = jdbc.queryForObject(
                "SELECT count(*) FROM audit_log WHERE event_type = 'LOGIN_FAILED' AND username = ? AND user_id IS NULL",
                Integer.class, unknownUsername);
        assertThat(unknownFailedAudit).isEqualTo(1);

        ResponseEntity<AuthErrorResponse> blank = rest.postForEntity("/login",
                new LoginRequest("", ""), AuthErrorResponse.class);
        assertThat(blank.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    /** Проверяет ротацию refresh-токена, хранение SHA-256-хэша в Redis с TTL и отказ при повторном использовании. */
    @Test
    void refreshRotatesTokenAndStoresHashInRedis() {
        String username = uniqueUsername("auth_refresh");
        TokenResponse first = registerUser(username, "password123");
        ResponseEntity<MeResponse> me = rest.exchange("/me", HttpMethod.GET,
                new HttpEntity<>(bearerHeaders(first.accessToken())), MeResponse.class);
        assertThat(me.getBody()).isNotNull();
        Long userId = me.getBody().id();

        String firstKey = refreshKey(first.refreshToken());
        assertThat(firstKey).doesNotContain(first.refreshToken()).hasSize("auth:refresh:".length() + 64);
        assertThat(redis.opsForValue().get(firstKey)).isEqualTo(userId.toString());
        Long ttl = redis.getExpire(firstKey, TimeUnit.SECONDS);
        assertThat(ttl).isNotNull().isPositive().isLessThanOrEqualTo(Duration.ofDays(7).toSeconds());

        ResponseEntity<TokenResponse> refreshed = rest.postForEntity("/refresh",
                new RefreshRequest(first.refreshToken()), TokenResponse.class);
        assertThat(refreshed.getStatusCode()).isEqualTo(HttpStatus.OK);
        TokenResponse second = refreshed.getBody();
        assertThat(second).isNotNull();
        assertThat(second.refreshToken()).isNotBlank().isNotEqualTo(first.refreshToken());
        assertThat(second.accessToken()).isNotBlank();
        assertThat(second.tokenType()).isEqualTo("Bearer");
        assertThat(second.expiresInSeconds()).isEqualTo(900L);

        assertThat(redis.hasKey(firstKey)).isFalse();
        String secondKey = refreshKey(second.refreshToken());
        assertThat(secondKey).doesNotContain(second.refreshToken());
        assertThat(redis.opsForValue().get(secondKey)).isEqualTo(userId.toString());
        Long secondTtl = redis.getExpire(secondKey, TimeUnit.SECONDS);
        assertThat(secondTtl).isNotNull().isPositive().isLessThanOrEqualTo(Duration.ofDays(7).toSeconds());

        ResponseEntity<AuthErrorResponse> reuse = rest.postForEntity("/refresh",
                new RefreshRequest(first.refreshToken()), AuthErrorResponse.class);
        assertThat(reuse.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        ResponseEntity<TokenResponse> refreshedAgain = rest.postForEntity("/refresh",
                new RefreshRequest(second.refreshToken()), TokenResponse.class);
        assertThat(refreshedAgain.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(refreshedAgain.getBody()).isNotNull();
        assertThat(refreshedAgain.getBody().refreshToken()).isNotEqualTo(second.refreshToken());

        Integer refreshSuccessAudit = jdbc.queryForObject(
                "SELECT count(*) FROM audit_log WHERE event_type = 'REFRESH_SUCCESS' AND user_id = ?",
                Integer.class, userId);
        assertThat(refreshSuccessAudit).isEqualTo(2);

        ResponseEntity<AuthErrorResponse> malformed = rest.postForEntity("/refresh",
                new RefreshRequest("not-base64-token"), AuthErrorResponse.class);
        assertThat(malformed.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    /** Проверяет logout: 204, отзыв refresh в Redis, отказ при последующем refresh и 401 без access-токена. */
    @Test
    void logoutRevokesRefreshToken() {
        String username = uniqueUsername("auth_logout");
        TokenResponse tokens = registerUser(username, "password123");
        Long userId = fetchMe(tokens.accessToken()).id();

        ResponseEntity<String> logoutResponse = rest.exchange("/logout", HttpMethod.POST,
                new HttpEntity<>(new LogoutRequest(tokens.refreshToken()), bearerHeaders(tokens.accessToken())),
                String.class);
        assertThat(logoutResponse.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(redis.hasKey(refreshKey(tokens.refreshToken()))).isFalse();

        ResponseEntity<AuthErrorResponse> refreshAfterLogout = rest.postForEntity("/refresh",
                new RefreshRequest(tokens.refreshToken()), AuthErrorResponse.class);
        assertThat(refreshAfterLogout.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        Integer logoutAudit = jdbc.queryForObject(
                "SELECT count(*) FROM audit_log WHERE event_type = 'LOGOUT' AND user_id = ?",
                Integer.class, userId);
        assertThat(logoutAudit).isEqualTo(1);

        HttpHeaders jsonHeaders = new HttpHeaders();
        jsonHeaders.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<String> logoutWithoutToken = rest.exchange("/logout", HttpMethod.POST,
                new HttpEntity<>(new LogoutRequest(tokens.refreshToken()), jsonHeaders), String.class);
        assertThat(logoutWithoutToken.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        TokenResponse another = registerUser(uniqueUsername("auth_logout2"), "password123");
        ResponseEntity<String> blankRefresh = rest.exchange("/logout", HttpMethod.POST,
                new HttpEntity<>(new LogoutRequest(" "), bearerHeaders(another.accessToken())), String.class);
        assertThat(blankRefresh.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    /** Проверяет, что logout с чужим refresh-токеном не отзывает токен другого пользователя (проверка владельца в Lua). */
    @Test
    void logoutDoesNotRevokeAnotherUsersRefreshToken() {
        TokenResponse userA = registerUser(uniqueUsername("auth_owner_a"), "password123");
        TokenResponse userB = registerUser(uniqueUsername("auth_owner_b"), "password123");

        ResponseEntity<String> logout = rest.exchange("/logout", HttpMethod.POST,
                new HttpEntity<>(new LogoutRequest(userB.refreshToken()), bearerHeaders(userA.accessToken())),
                String.class);
        assertThat(logout.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        ResponseEntity<TokenResponse> refreshB = rest.postForEntity("/refresh",
                new RefreshRequest(userB.refreshToken()), TokenResponse.class);
        assertThat(refreshB.getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<TokenResponse> refreshA = rest.postForEntity("/refresh",
                new RefreshRequest(userA.refreshToken()), TokenResponse.class);
        assertThat(refreshA.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    /** Проверяет, что /api/admin/rules недоступен анониму (401) и пользователю с ролью USER (403), но доступен ADMIN. */
    @Test
    void adminRulesRequireAdminRole() {
        ResponseEntity<AuthErrorResponse> anonymous = rest.getForEntity("/api/admin/rules", AuthErrorResponse.class);
        assertThat(anonymous.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        TokenResponse userTokens = registerUser(uniqueUsername("auth_user_role"), "password123");
        ResponseEntity<AuthErrorResponse> userGet = rest.exchange("/api/admin/rules", HttpMethod.GET,
                new HttpEntity<>(bearerHeaders(userTokens.accessToken())), AuthErrorResponse.class);
        assertThat(userGet.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        HttpHeaders userHeaders = bearerHeaders(userTokens.accessToken());
        userHeaders.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<String> userPost = rest.exchange("/api/admin/rules", HttpMethod.POST,
                new HttpEntity<>("{\"category\":\"TEST\",\"promoCode\":null,\"percent\":5}", userHeaders),
                String.class);
        assertThat(userPost.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<String> userDelete = rest.exchange("/api/admin/rules/1", HttpMethod.DELETE,
                new HttpEntity<>(bearerHeaders(userTokens.accessToken())), String.class);
        assertThat(userDelete.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<TokenResponse> adminLogin = rest.postForEntity("/login",
                new LoginRequest("admin", "admin12345"), TokenResponse.class);
        assertThat(adminLogin.getStatusCode()).isEqualTo(HttpStatus.OK);
        String adminToken = adminLogin.getBody().accessToken();

        MeResponse adminMe = fetchMe(adminToken);
        assertThat(adminMe.role()).isEqualTo("ADMIN");

        ResponseEntity<List<RuleResponse>> rules = rest.exchange("/api/admin/rules", HttpMethod.GET,
                new HttpEntity<>(bearerHeaders(adminToken)),
                new ParameterizedTypeReference<List<RuleResponse>>() {
                });
        assertThat(rules.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(rules.getBody()).isNotNull();
        assertThat(rules.getBody()).anySatisfy(rule -> {
            assertThat(rule.category()).isEqualTo("ELECTRONICS");
            assertThat(rule.promoCode()).isNull();
            assertThat(rule.percent()).isEqualByComparingTo("5");
            assertThat(rule.active()).isTrue();
        });
        assertThat(rules.getBody()).anySatisfy(rule -> {
            assertThat(rule.category()).isNull();
            assertThat(rule.promoCode()).isEqualTo("WB15");
            assertThat(rule.percent()).isEqualByComparingTo("15");
        });

        ResponseEntity<String> badPercent = rest.exchange("/api/admin/rules", HttpMethod.POST,
                new HttpEntity<>("{\"category\":\"BAD\",\"promoCode\":null,\"percent\":0}", bearerHeaders(adminToken)),
                String.class);
        assertThat(badPercent.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    /** Проверяет, что health-эндпоинт доступен без аутентификации. */
    @Test
    void healthEndpointIsPublic() {
        ResponseEntity<String> health = rest.getForEntity("/actuator/health", String.class);

        assertThat(health.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(health.getBody()).contains("\"status\":\"UP\"");
    }

    /** Регистрирует пользователя через HTTP и возвращает пару токенов. */
    private TokenResponse registerUser(String username, String password) {
        ResponseEntity<TokenResponse> response = rest.postForEntity("/register",
                new RegisterRequest(username, password), TokenResponse.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isNotNull();
        return response.getBody();
    }

    /** Запрашивает /me с Bearer-токеном и возвращает профиль пользователя. */
    private MeResponse fetchMe(String accessToken) {
        ResponseEntity<MeResponse> response = rest.exchange("/me", HttpMethod.GET,
                new HttpEntity<>(bearerHeaders(accessToken)), MeResponse.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        return response.getBody();
    }

    /** Формирует заголовки с Bearer-токеном и Content-Type JSON. */
    private HttpHeaders bearerHeaders(String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(accessToken);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }

    /** Строит ключ Redis для refresh-токена: префикс + SHA-256 hex. */
    private String refreshKey(String refreshToken) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(refreshToken.getBytes(StandardCharsets.UTF_8));
            return "auth:refresh:" + HexFormat.of().formatHex(hash);
        } catch (Exception exception) {
            throw new IllegalStateException("SHA-256 недоступен", exception);
        }
    }

    /** Генерирует уникальное имя пользователя с допустимыми символами. */
    private String uniqueUsername(String prefix) {
        return prefix + "_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }
}
