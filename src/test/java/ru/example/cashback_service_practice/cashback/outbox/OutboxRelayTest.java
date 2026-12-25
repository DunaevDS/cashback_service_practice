package ru.example.cashback_service_practice.cashback.outbox;

import io.micrometer.tracing.Tracer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import ru.example.cashback_service_practice.cashback.metrics.ProcessingMetrics;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Модульные тесты {@link OutboxRelay}: групповая фиксация неудачных и успешных строк.
 */
@ExtendWith(MockitoExtension.class)
class OutboxRelayTest {

    private static final int BATCH_SIZE = 100;
    private static final Duration SEND_TIMEOUT = Duration.ofSeconds(5);

    @Mock
    private OutboxJdbcRepository repository;
    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;
    @Mock
    private ProcessingMetrics metrics;
    @Mock
    private ObjectProvider<Tracer> tracerProvider;

    /** Конструктор по умолчанию для JUnit. */
    OutboxRelayTest() {
    }

    /** Проверяет, что все упавшие строки отмечаются одним вызовом markFailed, markSent не вызывается. */
    @Test
    void marksAllFailedRowsInSingleCallWhenAllPublicationsFail() {
        List<OutboxRow> rows = List.of(row(1L, "fail-1"), row(2L, "fail-2"), row(3L, "fail-3"));
        when(repository.lockUnsent(BATCH_SIZE)).thenReturn(rows);
        when(kafkaTemplate.send(ArgumentMatchers.<ProducerRecord<String, String>>any()))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker down")));

        OutboxRelay relay = new OutboxRelay(repository, kafkaTemplate, metrics, tracerProvider,
                BATCH_SIZE, SEND_TIMEOUT);
        relay.relay();

        ArgumentCaptor<List<Long>> failedCaptor = listCaptor();
        verify(repository, times(1)).markFailed(failedCaptor.capture());
        assertThat(failedCaptor.getValue()).containsExactly(1L, 2L, 3L);
        verify(repository, never()).markSent(any());
        verifyNoInteractions(metrics);
    }

    /** Проверяет смешанный пакет: markFailed получает только упавшие id, markSent — только успешные. */
    @Test
    void marksFailedAndSentRowsSeparatelyOnceForMixedBatch() {
        List<OutboxRow> rows = List.of(
                row(10L, "ok-1"),
                row(11L, "fail-1"),
                row(12L, "fail-2"),
                row(13L, "ok-2"));
        when(repository.lockUnsent(BATCH_SIZE)).thenReturn(rows);
        when(kafkaTemplate.send(ArgumentMatchers.<ProducerRecord<String, String>>any()))
                .thenAnswer(invocation -> {
                    ProducerRecord<String, String> record = invocation.getArgument(0);
                    if (record.value().contains("fail")) {
                        return CompletableFuture.failedFuture(new RuntimeException("broker down"));
                    }
                    return CompletableFuture.completedFuture(null);
                });

        OutboxRelay relay = new OutboxRelay(repository, kafkaTemplate, metrics, tracerProvider,
                BATCH_SIZE, SEND_TIMEOUT);
        relay.relay();

        ArgumentCaptor<List<Long>> failedCaptor = listCaptor();
        verify(repository, times(1)).markFailed(failedCaptor.capture());
        assertThat(failedCaptor.getValue()).containsExactly(11L, 12L);

        ArgumentCaptor<List<Long>> sentCaptor = listCaptor();
        verify(repository, times(1)).markSent(sentCaptor.capture());
        assertThat(sentCaptor.getValue()).containsExactly(10L, 13L);

        verify(metrics).recordOutboxPublished("purchases", 2);
    }

    /** Проверяет, что при полном успехе markFailed не вызывается, а markSent вызывается один раз. */
    @Test
    void marksAllRowsSentInSingleCallWithoutMarkFailedWhenAllSucceed() {
        List<OutboxRow> rows = List.of(row(20L, "ok-1"), row(21L, "ok-2"));
        when(repository.lockUnsent(BATCH_SIZE)).thenReturn(rows);
        when(kafkaTemplate.send(ArgumentMatchers.<ProducerRecord<String, String>>any()))
                .thenReturn(CompletableFuture.completedFuture((SendResult<String, String>) null));

        OutboxRelay relay = new OutboxRelay(repository, kafkaTemplate, metrics, tracerProvider,
                BATCH_SIZE, SEND_TIMEOUT);
        relay.relay();

        ArgumentCaptor<List<Long>> sentCaptor = listCaptor();
        verify(repository, times(1)).markSent(sentCaptor.capture());
        assertThat(sentCaptor.getValue()).containsExactly(20L, 21L);
        verify(repository, never()).markFailed(any());
        verify(metrics).recordOutboxPublished("purchases", 2);
    }

    /** Проверяет пустой пакет: ранний возврат без обращений к Kafka и метрикам. */
    @Test
    void returnsEarlyWhenNoRowsLocked() {
        when(repository.lockUnsent(BATCH_SIZE)).thenReturn(List.of());

        OutboxRelay relay = new OutboxRelay(repository, kafkaTemplate, metrics, tracerProvider,
                BATCH_SIZE, SEND_TIMEOUT);
        relay.relay();

        verify(repository).lockUnsent(BATCH_SIZE);
        verify(repository, never()).markFailed(any());
        verify(repository, never()).markSent(any());
        verifyNoInteractions(kafkaTemplate, metrics, tracerProvider);
    }

    /** Создаёт строку outbox без traceparent, чтобы tracer не использовался. */
    private static OutboxRow row(long id, String payload) {
        return new OutboxRow(id, UUID.randomUUID(), "PURCHASE", "agg-" + id, "PURCHASE_ACCRUED",
                "purchases", "key-" + id, payload, null);
    }

    /** Создаёт captor списка идентификаторов строк. */
    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<List<Long>> listCaptor() {
        return ArgumentCaptor.forClass(List.class);
    }
}
