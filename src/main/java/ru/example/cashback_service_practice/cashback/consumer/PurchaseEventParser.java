package ru.example.cashback_service_practice.cashback.consumer;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import ru.example.cashback_service_practice.cashback.domain.PurchaseEvent;
import ru.example.cashback_service_practice.cashback.exception.InvalidPurchaseEventException;

import java.math.BigDecimal;
import java.util.Locale;

/**
 * Разбирает и проверяет входные события покупок.
 *
 * <p>Решение: ручной парсинг и валидация позволяют отделить неисправимые ошибки данных
 * (InvalidPurchaseEventException не ретраится и сразу уходит в purchases.DLT) от временных
 * ошибок БД/сети, которые обрабатываются ретраями Kafka.</p>
 */
@Component
public class PurchaseEventParser {
    private final ObjectMapper objectMapper;

    /** Подключает настроенный JSON-десериализатор. */
    public PurchaseEventParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** Возвращает проверенное и нормализованное событие. */
    public PurchaseEvent parse(String json) {
        PurchaseEvent event;
        try {
            event = objectMapper.readValue(json, PurchaseEvent.class);
        } catch (JsonProcessingException | IllegalArgumentException ex) {
            throw new InvalidPurchaseEventException("Не удалось разобрать событие покупки", ex);
        }
        if (event == null) {
            throw new InvalidPurchaseEventException("Отсутствует событие покупки");
        }
        String purchaseId = normalizeText(event.purchaseId(), "purchaseId", 128, true, false);
        String userId = normalizeText(event.userId(), "userId", 128, true, false);
        String category = normalizeText(event.category(), "category", 64, true, true);
        String promoCode = normalizeText(event.promoCode(), "promoCode", 64, false, true);
        BigDecimal amount = event.amount();
        if (amount == null || amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 2
                || (long) amount.precision() - amount.scale() > 17) {
            throw new InvalidPurchaseEventException("amount должен быть положительным числом в формате NUMERIC(19,2)");
        }
        if (event.occurredAt() == null) {
            throw new InvalidPurchaseEventException("Отсутствует occurredAt");
        }
        return new PurchaseEvent(purchaseId, userId, amount.setScale(2), category, promoCode, event.occurredAt());
    }

    /** Нормализует текстовое поле и проверяет его обязательность и длину. */
    private static String normalizeText(String value, String field, int maxLength, boolean required, boolean upperCase) {
        String normalized = value == null ? null : value.trim();
        if (normalized == null || normalized.isBlank()) {
            if (required) {
                throw new InvalidPurchaseEventException("Отсутствует " + field);
            }
            return null;
        }
        if (upperCase) {
            normalized = normalized.toUpperCase(Locale.ROOT);
        }
        if (normalized.length() > maxLength) {
            throw new InvalidPurchaseEventException(field + " превышает допустимую длину " + maxLength);
        }
        return normalized;
    }
}
