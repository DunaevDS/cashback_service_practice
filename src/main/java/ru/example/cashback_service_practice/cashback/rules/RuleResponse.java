package ru.example.cashback_service_practice.cashback.rules;

import java.math.BigDecimal;

/** Представление правила для администратора. */
public record RuleResponse(Long id, String category, String promoCode, BigDecimal percent, boolean active) {
}
