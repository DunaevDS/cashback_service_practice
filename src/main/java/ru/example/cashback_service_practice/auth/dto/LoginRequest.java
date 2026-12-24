package ru.example.cashback_service_practice.auth.dto;

import jakarta.validation.constraints.NotBlank;

/** Содержит учётные данные для входа. */
public record LoginRequest(@NotBlank String username, @NotBlank String password) {

    /** Создаёт запрос на вход. */
    public LoginRequest {
    }
}
