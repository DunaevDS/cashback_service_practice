package ru.example.cashback_service_practice.cashback.exception;

/** Покупка не соответствует контракту входного события. */
public class InvalidPurchaseEventException extends RuntimeException {
    /** Создаёт ошибку валидации. */
    public InvalidPurchaseEventException(String message) {
        super(message);
    }

    /** Создаёт ошибку разбора события с причиной. */
    public InvalidPurchaseEventException(String message, Throwable cause) {
        super(message, cause);
    }
}
