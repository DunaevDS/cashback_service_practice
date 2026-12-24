package ru.example.cashback_service_practice.auth.web;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import ru.example.cashback_service_practice.auth.dto.AuthErrorResponse;

import java.time.Instant;
import java.util.stream.Collectors;

/** Преобразует ожидаемые ошибки API аутентификации в JSON-ответы. */
@RestControllerAdvice(basePackages = "ru.example.cashback_service_practice.auth")
public class AuthExceptionHandler {

    /** Создаёт обработчик ошибок аутентификации. */
    public AuthExceptionHandler() {
    }

    /** Возвращает HTTP-статус и сообщение сценария аутентификации. */
    @ExceptionHandler(AuthException.class)
    public ResponseEntity<AuthErrorResponse> handleAuthException(AuthException exception, HttpServletRequest request) {
        return response(exception.getStatus(), exception.getMessage(), request);
    }

    /** Возвращает сообщения валидации полей без отклонённых значений. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<AuthErrorResponse> handleValidation(MethodArgumentNotValidException exception,
                                                               HttpServletRequest request) {
        String message = exception.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .collect(Collectors.joining("; "));
        return response(HttpStatus.BAD_REQUEST, message.isEmpty() ? "Validation failed" : message, request);
    }

    /** Возвращает ошибку для отсутствующего или некорректного тела запроса. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<AuthErrorResponse> handleUnreadableBody(HttpServletRequest request) {
        return response(HttpStatus.BAD_REQUEST, "Invalid request body", request);
    }

    /** Возвращает конфликт при конкурентной регистрации, не раскрывая детали БД. */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<AuthErrorResponse> handleDataIntegrityViolation(HttpServletRequest request) {
        return response(HttpStatus.CONFLICT, "Username already exists", request);
    }

    /** Формирует общий формат ответа с временем и путём запроса. */
    private ResponseEntity<AuthErrorResponse> response(HttpStatus status, String message, HttpServletRequest request) {
        var error = new AuthErrorResponse(Instant.now(), status.value(), status.getReasonPhrase(), message,
                request.getRequestURI());
        return ResponseEntity.status(status).body(error);
    }
}
