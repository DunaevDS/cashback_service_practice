package ru.example.cashback_service_practice.cashback.metrics;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Модульные тесты расчёта лага Kafka {@link KafkaLagMetrics}.
 */
class KafkaLagMetricsTest {

    /** Конструктор по умолчанию для JUnit. */
    KafkaLagMetricsTest() {
    }

    /** Проверяет обычный случай: end=100, committed=40, лаг равен 60. */
    @Test
    void calculatesLagForCommittedOffset() {
        assertThat(KafkaLagMetrics.calculateLag(100L, 40L)).isEqualTo(60L);
    }

    /** Проверяет отсутствие committed-офсета (null): лаг равен end-офсету. */
    @Test
    void calculatesLagWhenCommittedOffsetIsMissing() {
        assertThat(KafkaLagMetrics.calculateLag(100L, null)).isEqualTo(100L);
    }

    /** Проверяет, что committed больше end-офсета не даёт отрицательного лага. */
    @Test
    void clampsNegativeLagToZero() {
        assertThat(KafkaLagMetrics.calculateLag(40L, 100L)).isEqualTo(0L);
    }

    /** Проверяет граничные значения committed: 0, отрицательный и равный end. */
    @Test
    void handlesEdgeCommittedOffsets() {
        assertThat(KafkaLagMetrics.calculateLag(100L, 0L)).isEqualTo(100L);
        assertThat(KafkaLagMetrics.calculateLag(100L, -10L)).isEqualTo(110L);
        assertThat(KafkaLagMetrics.calculateLag(100L, 100L)).isEqualTo(0L);
    }

    /** Проверяет нулевые и пустые границы топика. */
    @Test
    void handlesZeroEndOffset() {
        assertThat(KafkaLagMetrics.calculateLag(0L, 0L)).isEqualTo(0L);
        assertThat(KafkaLagMetrics.calculateLag(0L, null)).isEqualTo(0L);
        assertThat(KafkaLagMetrics.calculateLag(-5L, null)).isEqualTo(0L);
    }
}
