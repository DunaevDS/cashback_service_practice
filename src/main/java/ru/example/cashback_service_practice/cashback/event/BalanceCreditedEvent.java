package ru.example.cashback_service_practice.cashback.event;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Событие о пополнении кошелька. */
public record BalanceCreditedEvent(UUID eventId, String purchaseId, String userId, BigDecimal amount,
                                  String currency, Instant occurredAt, Instant createdAt) {
}
