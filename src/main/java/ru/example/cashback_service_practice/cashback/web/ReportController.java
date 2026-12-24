package ru.example.cashback_service_practice.cashback.web;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.example.cashback_service_practice.auth.security.AuthenticatedUser;
import ru.example.cashback_service_practice.cashback.analytics.AccrualReport;
import ru.example.cashback_service_practice.cashback.analytics.ReportService;

import java.time.Instant;

/** Предоставляет отчёты о начислениях с учётом доступа пользователя. */
@RestController
@RequestMapping("/api/reports")
public class ReportController {
    private final ReportService service;

    /** Подключает сервис аналитических отчётов. */
    public ReportController(ReportService service) {
        this.service = service;
    }

    /** Возвращает личный отчёт либо общий отчёт для администратора. */
    @GetMapping("/accruals")
    public AccrualReport accruals(
            @RequestParam("from") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam("to") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        if (principal == null || principal.id() == null) {
            throw new AccessDeniedException("Не определён пользователь отчёта");
        }
        String userIdFilter = "ADMIN".equals(principal.role()) ? null : principal.id().toString();
        return service.getReport(from, to, userIdFilter);
    }
}
