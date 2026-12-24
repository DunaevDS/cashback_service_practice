package ru.example.cashback_service_practice.auth.dto;

/** Возвращает пару токенов и срок действия access-токена. */
public record TokenResponse(String accessToken, String refreshToken, String tokenType, long expiresInSeconds) {

    /** Создаёт ответ с выданными токенами. */
    public TokenResponse {
    }
}
