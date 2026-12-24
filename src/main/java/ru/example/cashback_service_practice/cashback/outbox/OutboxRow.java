package ru.example.cashback_service_practice.cashback.outbox;

import java.util.UUID;

/** Сохранённое событие outbox с идентификатором строки. */
public record OutboxRow(Long id, UUID eventId, String aggregateType, String aggregateId, String eventType,
                        String topic, String partitionKey, String payload, String traceParent) {
}
