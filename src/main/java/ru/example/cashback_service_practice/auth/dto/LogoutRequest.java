package ru.example.cashback_service_practice.auth.dto;

import jakarta.validation.constraints.NotBlank;

/** Содержит refresh-токен для отзыва при выходе. */
public record LogoutRequest(@NotBlank String refreshToken) {

    /** Создаёт запрос на выход. */
    public LogoutRequest {
    }
}
