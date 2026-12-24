package ru.example.cashback_service_practice.cashback.rules;

import java.math.BigDecimal;

/** Данные активного правила для расчёта и кэширования. */
public record CashbackRuleView(Long id, String category, String promoCode, BigDecimal percent) {
}
