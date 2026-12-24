package ru.example.cashback_service_practice.cashback.analytics;

import org.springframework.stereotype.Service;
import ru.example.cashback_service_practice.cashback.exception.InvalidReportPeriodException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Формирует сводный отчёт по данным ClickHouse. */
@Service
public class ReportService {
    private final ClickHouseAnalyticsRepository repository;

    /** Подключает репозиторий аналитики. */
    public ReportService(ClickHouseAnalyticsRepository repository) {
        this.repository = repository;
    }

    /** Проверяет период и собирает итоговые суммы и разбивку по категориям. */
    public AccrualReport getReport(Instant from, Instant to, String userIdFilter) {
        if (from == null || to == null || !from.isBefore(to)) {
            throw new InvalidReportPeriodException("Необходимо указать период, в котором from раньше to");
        }
        List<CategoryReport> categories = repository.report(from, to, userIdFilter).stream()
                .map(row -> new CategoryReport(row.category(), row.purchaseCount(), row.cashbackTotal())).toList();
        BigDecimal total = categories.stream().map(CategoryReport::cashbackTotal)
                .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2);
        long count = categories.stream().mapToLong(CategoryReport::purchaseCount).sum();
        return new AccrualReport(from, to, userIdFilter, total, count, categories);
    }
}
