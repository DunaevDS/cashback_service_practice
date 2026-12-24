package ru.example.cashback_service_practice.cashback.web;

import java.time.Instant;

/** Стандартное тело ошибки REST API кешбэка. */
public record ApiError(Instant timestamp, int status, String error, String message, String path) {
}
