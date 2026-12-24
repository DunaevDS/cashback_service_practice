package ru.example.cashback_service_practice.auth.dto;

import java.math.BigDecimal;
import java.time.Instant;

/** Возвращает профиль текущего пользователя и баланс кошелька. */
public record MeResponse(Long id, String username, String role, BigDecimal balance, Instant createdAt) {

    /** Создаёт ответ с данными профиля. */
    public MeResponse {
    }
}
