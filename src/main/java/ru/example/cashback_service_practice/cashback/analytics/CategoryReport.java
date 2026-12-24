package ru.example.cashback_service_practice.cashback.analytics;

import java.math.BigDecimal;

/** Сумма кешбэка и число покупок в категории. */
public record CategoryReport(String category, long purchaseCount, BigDecimal cashbackTotal) {
}
