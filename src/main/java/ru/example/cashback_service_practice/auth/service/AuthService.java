package ru.example.cashback_service_practice.auth.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.example.cashback_service_practice.auth.dto.LoginRequest;
import ru.example.cashback_service_practice.auth.dto.LogoutRequest;
import ru.example.cashback_service_practice.auth.dto.MeResponse;
import ru.example.cashback_service_practice.auth.dto.RefreshRequest;
import ru.example.cashback_service_practice.auth.dto.RegisterRequest;
import ru.example.cashback_service_practice.auth.dto.TokenResponse;
import ru.example.cashback_service_practice.auth.entity.User;
import ru.example.cashback_service_practice.auth.repository.UserRepository;
import ru.example.cashback_service_practice.auth.security.JwtService;
import ru.example.cashback_service_practice.auth.web.AuthException;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

/**
 * Выполняет сценарии регистрации, входа, ротации, выхода и чтения профиля.
 *
 * <p>Решение: access-токен — короткий JWT (15 минут), refresh — непрозрачный токен в Redis
 * (7 дней) с ротацией при обновлении и отзывом при выходе. Регистрация выполняется в транзакции:
 * при недоступности Redis пользователь не останется созданным без сессии. Аудит пишется отдельно
 * через REQUIRES_NEW и не откатывается вместе с основным сценарием.</p>
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final int MAX_BCRYPT_PASSWORD_BYTES = 72;
    private static final BigDecimal EMPTY_BALANCE = BigDecimal.ZERO.setScale(2);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final RefreshTokenService refreshTokenService;
    private final AuditService auditService;
    private final JdbcTemplate jdbcTemplate;

    /** Подключает хранилища и компоненты безопасности. */
    public AuthService(UserRepository userRepository, PasswordEncoder passwordEncoder, JwtService jwtService,
                       RefreshTokenService refreshTokenService, AuditService auditService, JdbcTemplate jdbcTemplate) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.refreshTokenService = refreshTokenService;
        this.auditService = auditService;
        this.jdbcTemplate = jdbcTemplate;
    }

    /** Регистрирует пользователя и в той же транзакции выдаёт пару токенов. */
    @Transactional
    public TokenResponse register(RegisterRequest request) {
        if (userRepository.existsByUsername(request.username())) {
            throw new AuthException(HttpStatus.CONFLICT, "Username already exists");
        }
        if (exceedsBcryptLimit(request.password())) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "Password must not exceed 72 UTF-8 bytes");
        }
        // Если Redis недоступен, транзакция откатит создание пользователя; при гонке БД вернёт 409.
        User user = userRepository.saveAndFlush(
                User.create(request.username(), passwordEncoder.encode(request.password()), "USER"));
        TokenResponse tokens = issueTokens(user);
        recordAudit("USER_REGISTERED", user.getId(), user.getUsername(), null);
        return tokens;
    }

    /** Проверяет учётные данные, регистрирует результат входа и выдаёт токены. */
    public TokenResponse login(LoginRequest request) {
        User user = userRepository.findByUsername(request.username()).orElse(null);
        if (user == null || !user.isEnabled() || exceedsBcryptLimit(request.password())
                || !passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            recordAudit("LOGIN_FAILED", user == null ? null : user.getId(), request.username(), null);
            throw new AuthException(HttpStatus.UNAUTHORIZED, "Invalid username or password");
        }
        TokenResponse tokens = issueTokens(user);
        recordAudit("LOGIN_SUCCESS", user.getId(), user.getUsername(), null);
        return tokens;
    }

    /** Расходует предыдущий refresh-токен и выдаёт новую пару активному пользователю. */
    public TokenResponse refresh(RefreshRequest request) {
        Long userId = refreshTokenService.consume(request.refreshToken()).orElse(null);
        User user = userId == null ? null : userRepository.findById(userId).orElse(null);
        if (user == null || !user.isEnabled()) {
            recordAudit("REFRESH_FAILED", userId, user == null ? null : user.getUsername(), null);
            throw new AuthException(HttpStatus.UNAUTHORIZED, "Invalid or expired refresh token");
        }
        TokenResponse tokens = issueTokens(user);
        recordAudit("REFRESH_SUCCESS", userId, user.getUsername(), null);
        return tokens;
    }

    /** Отзывает refresh-токен текущего пользователя, если он ещё действует. */
    public void logout(Long authenticatedUserId, LogoutRequest request) {
        refreshTokenService.revoke(request.refreshToken(), authenticatedUserId);
        recordAudit("LOGOUT", authenticatedUserId, null, null);
    }

    /** Возвращает профиль активного пользователя и текущий баланс кошелька. */
    public MeResponse me(Long authenticatedUserId) {
        User user = userRepository.findById(authenticatedUserId)
                .filter(User::isEnabled)
                .orElseThrow(() -> new AuthException(HttpStatus.UNAUTHORIZED, "User is unavailable"));
        return new MeResponse(user.getId(), user.getUsername(), user.getRole(), readBalance(user.getId()),
                user.getCreatedAt());
    }

    /** Формирует Bearer-ответ с новой парой токенов. */
    private TokenResponse issueTokens(User user) {
        String accessToken = jwtService.generateAccessToken(user);
        String refreshToken = refreshTokenService.issue(user.getId());
        return new TokenResponse(accessToken, refreshToken, "Bearer", jwtService.accessTokenTtlSeconds());
    }

    /** Читает баланс по строковому идентификатору, возвращая ноль при отсутствии кошелька. */
    private BigDecimal readBalance(Long userId) {
        try {
            return jdbcTemplate.queryForObject("SELECT balance FROM wallets WHERE user_id = ?",
                    BigDecimal.class, userId.toString());
        } catch (EmptyResultDataAccessException exception) {
            return EMPTY_BALANCE;
        }
    }

    /** Проверяет ограничение BCrypt по байтам, а не по числу символов. */
    private boolean exceedsBcryptLimit(String password) {
        return password.getBytes(StandardCharsets.UTF_8).length > MAX_BCRYPT_PASSWORD_BYTES;
    }

    /** Изолирует также ошибки старта и завершения транзакции, возникающие в прокси аудита. */
    private void recordAudit(String eventType, Long userId, String username, String details) {
        try {
            auditService.record(eventType, userId, username, details);
        } catch (RuntimeException exception) {
            log.error("Failed to complete auth audit event {}", eventType, exception);
        }
    }
}
