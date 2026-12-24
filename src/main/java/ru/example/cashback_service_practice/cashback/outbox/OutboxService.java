package ru.example.cashback_service_practice.cashback.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Добавляет исходящие события в транзакцию вызывающего сервиса.
 *
 * <p>Решение (transactional outbox): событие сохраняется в той же транзакции, что и баланс,
 * поэтому публикация не может опередить коммит или потеряться при падении после коммита.
 * {@code MANDATORY} запрещает запись вне транзакции. Доставка at-least-once, потребители
 * дедуплицируют по eventId/purchaseId; trace_parent связывает публикацию с исходным span.</p>
 */
@Component
public class OutboxService {
    private final OutboxJdbcRepository repository;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<Tracer> tracerProvider;

    /** Подключает хранилище, сериализацию и необязательную трассировку. */
    public OutboxService(OutboxJdbcRepository repository, ObjectMapper objectMapper,
                         ObjectProvider<Tracer> tracerProvider) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.tracerProvider = tracerProvider;
    }

    /** Сериализует и сохраняет событие, требуя активной транзакции. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(UUID eventId, String aggregateType, String aggregateId, String eventType, String topic,
                        String partitionKey, Object payload) {
        try {
            repository.insert(new OutboxMessage(eventId, aggregateType, aggregateId, eventType, topic,
                    partitionKey, objectMapper.writeValueAsString(payload), currentTraceParent()));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Не удалось сериализовать событие outbox", ex);
        }
    }

    /** Формирует значение W3C traceparent из текущего span при его наличии. */
    private String currentTraceParent() {
        Tracer tracer = tracerProvider.getIfAvailable();
        Span span = tracer == null ? null : tracer.currentSpan();
        return span == null ? null : "00-" + span.context().traceId() + "-" + span.context().spanId() + "-01";
    }
}
