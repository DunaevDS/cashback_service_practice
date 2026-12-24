package ru.example.cashback_service_practice.cashback.rules;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

/** Входные данные для создания или обновления правила. */
public record RuleRequest(String category, String promoCode,
                          @NotNull @DecimalMin("0.01") @DecimalMax("100.00")
                          @Digits(integer = 3, fraction = 4) BigDecimal percent) {
}
