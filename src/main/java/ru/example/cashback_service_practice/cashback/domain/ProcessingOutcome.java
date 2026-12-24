package ru.example.cashback_service_practice.cashback.domain;

/** Итог обработки покупки. */
public enum ProcessingOutcome {
    ACCRUED, DUPLICATE, NO_RULE
}
