package ru.example.cashback_service_practice.cashback.analytics;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Итоговый отчёт о начислениях с разбивкой по категориям. */
public record AccrualReport(Instant from, Instant to, String userId, BigDecimal totalCashback,
                            long purchaseCount, List<CategoryReport> byCategory) {
}
