package ru.example.cashback_service_practice.auth.web;

import org.springframework.http.HttpStatus;

/** Описывает ожидаемую ошибку сценария аутентификации. */
public class AuthException extends RuntimeException {

    private final HttpStatus status;

    /** Создаёт ошибку с HTTP-статусом и безопасным для клиента сообщением. */
    public AuthException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    /** Возвращает HTTP-статус ошибки. */
    public HttpStatus getStatus() {
        return status;
    }
}
