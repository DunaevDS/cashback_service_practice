package ru.example.cashback_service_practice.cashback.metrics;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ru.example.cashback_service_practice.cashback.domain.ProcessingOutcome;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Модульные тесты метрик обработки покупок {@link ProcessingMetrics}.
 */
class ProcessingMetricsTest {

    private SimpleMeterRegistry registry;
    private ProcessingMetrics metrics;

    /** Конструктор по умолчанию для JUnit. */
    ProcessingMetricsTest() {
    }

    /** Создаёт новый реестр метрик и компонент метрик перед каждым тестом. */
    @BeforeEach
    void setUp() {
        registry = new SimpleMeterRegistry();
        metrics = new ProcessingMetrics(registry);
    }

    /** Проверяет, что при создании зарегистрированы счётчики исходов, таймеры, счётчики ошибок и gauge. */
    @Test
    void registersAllMetersOnCreation() {
        for (ProcessingOutcome outcome : ProcessingOutcome.values()) {
            String result = outcome.name().toLowerCase();
            assertThat(registry.get("cashback.purchases.processed").tag("result", result).counter().count()).isZero();
            assertThat(registry.get("cashback.purchase.processing").tag("result", result).timer().count()).isZero();
        }
        assertThat(registry.get("cashback.purchase.processing").tag("result", "error").timer().count()).isZero();
        for (String reason : new String[]{"invalid_event", "db", "processing"}) {
            assertThat(registry.get("cashback.purchases.failed").tag("reason", reason).counter().count()).isZero();
        }
        assertThat(registry.get("cashback.processing.error.ratio").gauge().value()).isZero();
    }

    /** Проверяет увеличение счётчиков и таймеров для каждого исхода обработки. */
    @Test
    void recordsOutcomesInCountersAndTimers() {
        for (ProcessingOutcome outcome : ProcessingOutcome.values()) {
            Timer.Sample sample = metrics.start();
            metrics.recordOutcome(outcome, sample);
        }

        for (ProcessingOutcome outcome : ProcessingOutcome.values()) {
            String result = outcome.name().toLowerCase();
            assertThat(registry.get("cashback.purchases.processed").tag("result", result).counter().count())
                    .isEqualTo(1.0);
            assertThat(registry.get("cashback.purchase.processing").tag("result", result).timer().count())
                    .isEqualTo(1L);
        }
        assertThat(metrics.errorRatio()).isZero();
    }

    /** Проверяет расчёт errorRatio = failed / (processed + failed) после успешных и ошибочных исходов. */
    @Test
    void calculatesErrorRatio() {
        metrics.recordOutcome(ProcessingOutcome.ACCRUED, metrics.start());
        metrics.recordOutcome(ProcessingOutcome.ACCRUED, metrics.start());
        metrics.recordOutcome(ProcessingOutcome.DUPLICATE, metrics.start());
        metrics.recordFailure("invalid_event", metrics.start(), new RuntimeException("bad"));

        assertThat(metrics.errorRatio()).isCloseTo(0.25, within(1e-9));
        assertThat(registry.get("cashback.processing.error.ratio").gauge().value()).isCloseTo(0.25, within(1e-9));
    }

    /** Проверяет, что при отсутствии событий errorRatio равно 0, а при одних ошибках — 1. */
    @Test
    void handlesZeroAndFullErrorRatio() {
        assertThat(metrics.errorRatio()).isZero();

        metrics.recordFailure("db", metrics.start(), new RuntimeException("db down"));

        assertThat(metrics.errorRatio()).isCloseTo(1.0, within(1e-9));
    }

    /** Проверяет маппинг причин ошибок: известные причины пишутся в свои счётчики, неизвестные/null — в processing. */
    @Test
    void mapsFailureReasonsToCounters() {
        metrics.recordFailure("invalid_event", metrics.start(), new RuntimeException("bad"));
        metrics.recordFailure("db", metrics.start(), new RuntimeException("db"));
        metrics.recordFailure("unknown_reason", metrics.start(), new RuntimeException("x"));
        metrics.recordFailure(null, metrics.start(), new RuntimeException("y"));

        assertThat(registry.get("cashback.purchases.failed").tag("reason", "invalid_event").counter().count())
                .isEqualTo(1.0);
        assertThat(registry.get("cashback.purchases.failed").tag("reason", "db").counter().count())
                .isEqualTo(1.0);
        assertThat(registry.get("cashback.purchases.failed").tag("reason", "processing").counter().count())
                .isEqualTo(2.0);
        assertThat(registry.get("cashback.purchase.processing").tag("result", "error").timer().count())
                .isEqualTo(4L);
    }

    /** Проверяет инкремент счётчика опубликованных outbox-событий по топикам. */
    @Test
    void recordsOutboxPublishedByTopic() {
        metrics.recordOutboxPublished("balance-credits", 2);
        metrics.recordOutboxPublished("balance-credits", 1);
        metrics.recordOutboxPublished("cashback-analytics", 5);

        assertThat(registry.get("cashback.outbox.published").tag("topic", "balance-credits").counter().count())
                .isEqualTo(3.0);
        assertThat(registry.get("cashback.outbox.published").tag("topic", "cashback-analytics").counter().count())
                .isEqualTo(5.0);
    }
}
