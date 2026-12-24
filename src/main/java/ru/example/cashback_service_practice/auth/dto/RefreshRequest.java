package ru.example.cashback_service_practice.auth.dto;

import jakarta.validation.constraints.NotBlank;

/** Содержит refresh-токен для выдачи новой пары токенов. */
public record RefreshRequest(@NotBlank String refreshToken) {

    /** Создаёт запрос на ротацию токенов. */
    public RefreshRequest {
    }
}
