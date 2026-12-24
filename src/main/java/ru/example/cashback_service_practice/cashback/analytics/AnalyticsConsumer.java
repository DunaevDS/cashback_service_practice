package ru.example.cashback_service_practice.cashback.analytics;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import ru.example.cashback_service_practice.cashback.event.AccrualCreatedEvent;
import ru.example.cashback_service_practice.cashback.exception.InvalidAnalyticsEventException;

/**
 * Переносит события начислений из Kafka в ClickHouse.
 *
 * <p>Решение: события приходят через outbox и Kafka, поэтому недоступность ClickHouse не блокирует
 * начисление кешбэка. Ошибки записи ретраятся обработчиком Kafka и после исчерпания попыток
 * уходят в cashback-analytics.DLT; отчёты видны с задержкой доставки.</p>
 */
@Component
public class AnalyticsConsumer {
    private static final Logger log = LoggerFactory.getLogger(AnalyticsConsumer.class);
    private final ObjectMapper objectMapper;
    private final ClickHouseAnalyticsRepository repository;

    /** Подключает парсер JSON и хранилище аналитики. */
    public AnalyticsConsumer(ObjectMapper objectMapper, ClickHouseAnalyticsRepository repository) {
        this.objectMapper = objectMapper;
        this.repository = repository;
    }

    /** Записывает начисление, делегируя повторные попытки обработчику Kafka. */
    @KafkaListener(topics = "${cashback.kafka.analytics-topic:cashback-analytics}",
            groupId = "${cashback.kafka.analytics-group:cashback-analytics-writer}")
    public void onAccrual(ConsumerRecord<String, String> record) {
        try {
            AccrualCreatedEvent event = parse(record.value());
            MDC.put("purchaseId", event.purchaseId());
            repository.insert(event);
            log.debug("Начисление записано в ClickHouse: topic={}, partition={}, offset={}",
                    record.topic(), record.partition(), record.offset());
        } finally {
            MDC.remove("purchaseId");
        }
    }

    /** Разбирает JSON и проверяет наличие обязательных полей начисления. */
    private AccrualCreatedEvent parse(String json) {
        AccrualCreatedEvent event;
        try {
            event = objectMapper.readValue(json, AccrualCreatedEvent.class);
        } catch (JsonProcessingException | IllegalArgumentException ex) {
            throw new InvalidAnalyticsEventException("Не удалось разобрать событие начисления", ex);
        }
        if (event == null || event.eventId() == null || event.purchaseId() == null || event.purchaseId().isBlank()
                || event.userId() == null || event.userId().isBlank() || event.category() == null
                || event.category().isBlank() || event.purchaseAmount() == null || event.percent() == null
                || event.cashbackAmount() == null || event.accruedAt() == null || event.createdAt() == null) {
            throw new InvalidAnalyticsEventException("В событии начисления отсутствуют обязательные поля");
        }
        return event;
    }
}
