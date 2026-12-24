package ru.example.cashback_service_practice.cashback.analytics;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.example.cashback_service_practice.cashback.exception.InvalidReportPeriodException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Модульные тесты агрегации отчёта {@link ReportService}.
 */
@ExtendWith(MockitoExtension.class)
class ReportServiceTest {

    private static final Instant FROM = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-02-01T00:00:00Z");

    @Mock
    private ClickHouseAnalyticsRepository repository;

    /** Конструктор по умолчанию для JUnit. */
    ReportServiceTest() {
    }

    /** Проверяет агрегацию: сумма, количество покупок и список по категориям в исходном порядке. */
    @Test
    void aggregatesTotalsAndCategories() {
        ReportService service = new ReportService(repository);
        when(repository.report(FROM, TO, "42")).thenReturn(List.of(
                new AccrualReportRow("ELECTRONICS", 1, new BigDecimal("50.00")),
                new AccrualReportRow("BOOKS", 2, new BigDecimal("14.00"))));

        AccrualReport report = service.getReport(FROM, TO, "42");

        assertThat(report.from()).isEqualTo(FROM);
        assertThat(report.to()).isEqualTo(TO);
        assertThat(report.userId()).isEqualTo("42");
        assertThat(report.totalCashback()).isEqualTo(new BigDecimal("64.00"));
        assertThat(report.purchaseCount()).isEqualTo(3L);
        assertThat(report.byCategory()).containsExactly(
                new CategoryReport("ELECTRONICS", 1, new BigDecimal("50.00")),
                new CategoryReport("BOOKS", 2, new BigDecimal("14.00")));
    }

    /** Проверяет пустой результат репозитория: итог 0.00, счётчик 0, список категорий пуст. */
    @Test
    void returnsZeroTotalsForEmptyRepositoryResult() {
        ReportService service = new ReportService(repository);
        when(repository.report(FROM, TO, null)).thenReturn(List.of());

        AccrualReport report = service.getReport(FROM, TO, null);

        assertThat(report.totalCashback()).isEqualTo(new BigDecimal("0.00"));
        assertThat(report.purchaseCount()).isZero();
        assertThat(report.byCategory()).isEmpty();
        assertThat(report.userId()).isNull();
    }

    /** Проверяет, что фильтр по пользователю передаётся в репозиторий без изменений. */
    @Test
    void passesUserFilterToRepository() {
        ReportService service = new ReportService(repository);
        when(repository.report(FROM, TO, "7")).thenReturn(List.of());

        service.getReport(FROM, TO, "7");

        verify(repository).report(FROM, TO, "7");
    }

    /** Проверяет ошибку при пустом периоде (from == to). */
    @Test
    void rejectsEqualPeriodBounds() {
        ReportService service = new ReportService(repository);

        assertThatThrownBy(() -> service.getReport(FROM, FROM, null))
                .isInstanceOf(InvalidReportPeriodException.class);
        verifyNoInteractions(repository);
    }

    /** Проверяет ошибку при перевёрнутом периоде (from > to). */
    @Test
    void rejectsReversedPeriod() {
        ReportService service = new ReportService(repository);

        assertThatThrownBy(() -> service.getReport(TO, FROM, null))
                .isInstanceOf(InvalidReportPeriodException.class);
        verifyNoInteractions(repository);
    }

    /** Проверяет ошибку при null-границах периода. */
    @Test
    void rejectsNullPeriodBounds() {
        ReportService service = new ReportService(repository);

        assertThatThrownBy(() -> service.getReport(null, TO, null))
                .isInstanceOf(InvalidReportPeriodException.class);
        assertThatThrownBy(() -> service.getReport(FROM, null, null))
                .isInstanceOf(InvalidReportPeriodException.class);
        verifyNoInteractions(repository);
    }
}
