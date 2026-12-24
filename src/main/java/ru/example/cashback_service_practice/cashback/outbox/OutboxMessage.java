package ru.example.cashback_service_practice.cashback.outbox;

import java.util.UUID;

/** Данные события для записи в outbox. */
public record OutboxMessage(UUID eventId, String aggregateType, String aggregateId, String eventType, String topic,
                            String partitionKey, String payloadJson, String traceParent) {
}
