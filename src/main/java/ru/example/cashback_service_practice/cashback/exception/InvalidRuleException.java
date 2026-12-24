package ru.example.cashback_service_practice.cashback.exception;

/** Некорректные данные правила начисления. */
public class InvalidRuleException extends RuntimeException {
    /** Создаёт ошибку с описанием некорректных данных. */
    public InvalidRuleException(String message) {
        super(message);
    }
}
