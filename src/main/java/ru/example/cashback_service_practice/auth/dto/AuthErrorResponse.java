package ru.example.cashback_service_practice.auth.dto;

import java.time.Instant;

/** Описывает ошибку запроса к защищённому ресурсу или API аутентификации. */
public record AuthErrorResponse(Instant timestamp, int status, String error, String message, String path) {

    /** Создаёт ответ с описанием ошибки. */
    public AuthErrorResponse {
    }
}
