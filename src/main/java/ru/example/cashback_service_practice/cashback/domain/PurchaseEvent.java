package ru.example.cashback_service_practice.cashback.domain;

import java.math.BigDecimal;
import java.time.Instant;

/** Входное событие о покупке. */
public record PurchaseEvent(String purchaseId, String userId, BigDecimal amount, String category,
                            String promoCode, Instant occurredAt) {
}
