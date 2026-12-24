package ru.example.cashback_service_practice.cashback.exception;

/** Запрошенное правило не существует. */
public class RuleNotFoundException extends RuntimeException {
    /** Создаёт ошибку для указанного идентификатора. */
    public RuleNotFoundException(Long id) {
        super("Правило не найдено: " + id);
    }
}
