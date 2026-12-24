package ru.example.cashback_service_practice.cashback.web;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import ru.example.cashback_service_practice.cashback.exception.InvalidReportPeriodException;
import ru.example.cashback_service_practice.cashback.exception.InvalidRuleException;
import ru.example.cashback_service_practice.cashback.exception.RuleNotFoundException;

import java.time.Instant;
import java.util.stream.Collectors;

/** Преобразует ошибки контроллеров кешбэка в единый формат ответа. */
@RestControllerAdvice(basePackages = "ru.example.cashback_service_practice.cashback")
public class CashbackExceptionHandler {
    /** Возвращает 404 для отсутствующего правила. */
    @ExceptionHandler(RuleNotFoundException.class)
    public ResponseEntity<ApiError> notFound(RuleNotFoundException ex, HttpServletRequest request) {
        return error(HttpStatus.NOT_FOUND, ex.getMessage(), request);
    }

    /** Возвращает 400 для некорректных данных правила или периода. */
    @ExceptionHandler({InvalidRuleException.class, InvalidReportPeriodException.class})
    public ResponseEntity<ApiError> invalidInput(RuntimeException ex, HttpServletRequest request) {
        return error(HttpStatus.BAD_REQUEST, ex.getMessage(), request);
    }

    /** Возвращает 400 для некорректного аргумента без раскрытия внутренних данных. */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiError> illegalArgument(HttpServletRequest request) {
        return error(HttpStatus.BAD_REQUEST, "Некорректный аргумент запроса", request);
    }

    /** Возвращает 400 с сообщениями по полям, не прошедшим валидацию. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> validation(MethodArgumentNotValidException ex, HttpServletRequest request) {
        String message = ex.getBindingResult().getFieldErrors().stream()
                .map(field -> field.getField() + ": " + field.getDefaultMessage()).collect(Collectors.joining("; "));
        return error(HttpStatus.BAD_REQUEST, message.isBlank() ? "Запрос не прошёл валидацию" : message, request);
    }

    /** Возвращает 400 при отсутствующем или нечитаемом JSON. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiError> unreadableBody(HttpServletRequest request) {
        return error(HttpStatus.BAD_REQUEST, "Отсутствует или некорректно тело запроса", request);
    }

    /** Возвращает 400 для параметра неверного типа. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiError> typeMismatch(MethodArgumentTypeMismatchException ex, HttpServletRequest request) {
        return error(HttpStatus.BAD_REQUEST, "Некорректный формат параметра: " + ex.getName(), request);
    }

    /** Возвращает 400 для отсутствующего обязательного параметра. */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiError> missingParameter(MissingServletRequestParameterException ex,
                                                    HttpServletRequest request) {
        return error(HttpStatus.BAD_REQUEST, "Отсутствует параметр: " + ex.getParameterName(), request);
    }

    /** Собирает HTTP-ответ с отметкой времени и путём запроса. */
    private static ResponseEntity<ApiError> error(HttpStatus status, String message, HttpServletRequest request) {
        return ResponseEntity.status(status).body(new ApiError(Instant.now(), status.value(), status.getReasonPhrase(),
                message, request.getRequestURI()));
    }
}
