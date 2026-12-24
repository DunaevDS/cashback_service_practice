package ru.example.cashback_service_practice.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Содержит имя пользователя и пароль для регистрации. */
public record RegisterRequest(
        @NotBlank @Size(min = 3, max = 64) @Pattern(regexp = "^[a-zA-Z0-9_.-]+$") String username,
        @NotBlank @Size(min = 8, max = 72) String password) {

    /** Создаёт запрос, поля которого проверяются при обработке HTTP-запроса. */
    public RegisterRequest {
    }
}
