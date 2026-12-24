package ru.example.cashback_service_practice.cashback.event;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Событие о начислении кешбэка для аналитики. */
public record AccrualCreatedEvent(UUID eventId, String purchaseId, String userId, BigDecimal purchaseAmount,
                                  String category, String promoCode, BigDecimal percent, BigDecimal cashbackAmount,
                                  Instant accruedAt, Instant createdAt) {
}
