package ru.example.cashback_service_practice.cashback.exception;

/** Границы периода отчёта отсутствуют или задан неверный порядок. */
public class InvalidReportPeriodException extends RuntimeException {
    /** Создаёт ошибку с описанием некорректного периода. */
    public InvalidReportPeriodException(String message) {
        super(message);
    }
}
