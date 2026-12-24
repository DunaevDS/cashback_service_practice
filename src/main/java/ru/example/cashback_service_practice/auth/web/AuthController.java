package ru.example.cashback_service_practice.auth.web;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ru.example.cashback_service_practice.auth.dto.LoginRequest;
import ru.example.cashback_service_practice.auth.dto.LogoutRequest;
import ru.example.cashback_service_practice.auth.dto.MeResponse;
import ru.example.cashback_service_practice.auth.dto.RefreshRequest;
import ru.example.cashback_service_practice.auth.dto.RegisterRequest;
import ru.example.cashback_service_practice.auth.dto.TokenResponse;
import ru.example.cashback_service_practice.auth.security.AuthenticatedUser;
import ru.example.cashback_service_practice.auth.service.AuthService;

/** Публикует эндпоинты аутентификации и профиля с двумя наборами путей. */
@RestController
public class AuthController {

    private final AuthService authService;

    /** Подключает сервис сценариев аутентификации. */
    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    /** Создаёт учётную запись и возвращает первую пару токенов. */
    @PostMapping({"/register", "/api/auth/register"})
    @ResponseStatus(HttpStatus.CREATED)
    public TokenResponse register(@Valid @RequestBody RegisterRequest request) {
        return authService.register(request);
    }

    /** Проверяет учётные данные и возвращает пару токенов. */
    @PostMapping({"/login", "/api/auth/login"})
    public TokenResponse login(@Valid @RequestBody LoginRequest request) {
        return authService.login(request);
    }

    /** Заменяет действующий refresh-токен новой парой токенов. */
    @PostMapping({"/refresh", "/api/auth/refresh"})
    public TokenResponse refresh(@Valid @RequestBody RefreshRequest request) {
        return authService.refresh(request);
    }

    /** Отзывает refresh-токен текущего пользователя без тела ответа. */
    @PostMapping({"/logout", "/api/auth/logout"})
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@AuthenticationPrincipal AuthenticatedUser user, @Valid @RequestBody LogoutRequest request) {
        authService.logout(user.id(), request);
    }

    /** Возвращает профиль и баланс текущего пользователя. */
    @GetMapping({"/me", "/api/auth/me"})
    public MeResponse me(@AuthenticationPrincipal AuthenticatedUser user) {
        return authService.me(user.id());
    }
}
