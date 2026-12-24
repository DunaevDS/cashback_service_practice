package ru.example.cashback_service_practice.cashback.exception;

/** Событие аналитики не соответствует ожидаемому формату. */
public class InvalidAnalyticsEventException extends RuntimeException {
    /** Создаёт ошибку валидации события. */
    public InvalidAnalyticsEventException(String message) {
        super(message);
    }

    /** Создаёт ошибку разбора события с причиной. */
    public InvalidAnalyticsEventException(String message, Throwable cause) {
        super(message, cause);
    }
}
