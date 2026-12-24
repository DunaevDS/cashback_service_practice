package ru.example.cashback_service_practice.cashback.analytics;

import java.math.BigDecimal;

/** Строка агрегированного запроса ClickHouse по категории. */
public record AccrualReportRow(String category, long purchaseCount, BigDecimal cashbackTotal) {
}
