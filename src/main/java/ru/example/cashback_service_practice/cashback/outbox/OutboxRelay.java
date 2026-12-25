package ru.example.cashback_service_practice.cashback.outbox;

import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import ru.example.cashback_service_practice.cashback.metrics.ProcessingMetrics;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

/**
 * Публикует события outbox в Kafka с доставкой at-least-once и повторами неудачных строк.
 *
 * <p>Решение: пачка захватывается {@code FOR UPDATE SKIP LOCKED} (можно запускать несколько
 * релеев), отправка синхронная — sent_at фиксируется только после подтверждения брокера.
 * Возможны дубли при сбое между подтверждением и коммитом, поэтому нужна идемпотентность
 * потребителей. Неудачная строка получает backoff и не блокирует остальные. Отправка внутри
 * транзакции держит блокировки строк пачки — компромисс ради простоты; при больших объёмах
 * нужны отдельные шаги claim → publish → mark.</p>
 */
@Component
public class OutboxRelay {
    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final Pattern TRACE_PARENT = Pattern.compile("00-([0-9a-f]{32})-([0-9a-f]{16})-(0[01])");

    private final OutboxJdbcRepository repository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ProcessingMetrics metrics;
    private final ObjectProvider<Tracer> tracerProvider;
    private final int batchSize;
    private final Duration sendTimeout;

    /** Подключает инфраструктуру публикации, размер пакета и таймаут. */
    public OutboxRelay(OutboxJdbcRepository repository, KafkaTemplate<String, String> kafkaTemplate,
                       ProcessingMetrics metrics, ObjectProvider<Tracer> tracerProvider,
                       @Value("${cashback.outbox.batch-size:100}") int batchSize,
                       @Value("${cashback.outbox.send-timeout:5s}") Duration sendTimeout) {
        this.repository = repository;
        this.kafkaTemplate = kafkaTemplate;
        this.metrics = metrics;
        this.tracerProvider = tracerProvider;
        this.batchSize = batchSize;
        this.sendTimeout = sendTimeout;
    }

    /** Публикует пачку, фиксируя успешные строки и откладывая неудачные с backoff. */
    @Transactional
    @Scheduled(fixedDelayString = "${cashback.outbox.poll-interval:500ms}",
            initialDelayString = "${cashback.outbox.initial-delay:1500ms}")
    public void relay() {
        List<OutboxRow> rows = repository.lockUnsent(batchSize);
        if (rows.isEmpty()) {
            return;
        }
        List<Long> sentIds = new ArrayList<>();
        List<Long> failedIds = new ArrayList<>();
        Map<String, Integer> countsByTopic = new HashMap<>();
        for (OutboxRow row : rows) {
            try {
                publish(row);
                sentIds.add(row.id());
                countsByTopic.merge(row.topic(), 1, Integer::sum);
            } catch (RuntimeException ex) {
                if (Thread.currentThread().isInterrupted()) {
                    throw ex;
                }
                failedIds.add(row.id());
                log.error("Не удалось опубликовать событие outbox: id={}, topic={}, повтор будет позже",
                        row.id(), row.topic(), ex);
            }
        }
        if (!failedIds.isEmpty()) {
            repository.markFailed(failedIds);
        }
        if (sentIds.isEmpty()) {
            return;
        }
        repository.markSent(sentIds);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                /** Учитывает только строки, для которых зафиксированы статусы отправки. */
                @Override
                public void afterCommit() {
                    recordPublication(sentIds.size(), countsByTopic);
                }
            });
        } else {
            recordPublication(sentIds.size(), countsByTopic);
        }
    }

    /** Публикует событие и синхронно ждёт подтверждения брокера. */
    private void publish(OutboxRow row) {
        var record = new ProducerRecord<String, String>(row.topic(), row.partitionKey(), row.payload());
        if (row.traceParent() != null && !row.traceParent().isBlank()) {
            record.headers().add("traceparent", row.traceParent().getBytes(StandardCharsets.UTF_8));
        }
        try {
            sendWithTraceParent(record, row.traceParent());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Публикация outbox прервана, id=" + row.id(), ex);
        } catch (ExecutionException | TimeoutException ex) {
            throw new IllegalStateException("Не подтверждена публикация outbox, id=" + row.id(), ex);
        }
    }

    /** Восстанавливает родителя Kafka observation, который сам обновляет заголовок traceparent. */
    private void sendWithTraceParent(ProducerRecord<String, String> record, String traceParent)
            throws InterruptedException, ExecutionException, TimeoutException {
        Tracer tracer = traceParent == null ? null : tracerProvider.getIfAvailable();
        if (tracer == null) {
            kafkaTemplate.send(record).get(sendTimeout.toMillis(), TimeUnit.MILLISECONDS);
            return;
        }
        var matcher = TRACE_PARENT.matcher(traceParent);
        if (!matcher.matches()) {
            kafkaTemplate.send(record).get(sendTimeout.toMillis(), TimeUnit.MILLISECONDS);
            return;
        }
        TraceContext parent = tracer.traceContextBuilder().traceId(matcher.group(1)).spanId(matcher.group(2))
                .sampled("01".equals(matcher.group(3))).build();
        try (var scope = tracer.currentTraceContext().newScope(parent)) {
            kafkaTemplate.send(record).get(sendTimeout.toMillis(), TimeUnit.MILLISECONDS);
        }
    }

    /** Записывает счётчики публикации и размер обработанного пакета. */
    private void recordPublication(int count, Map<String, Integer> countsByTopic) {
        countsByTopic.forEach(metrics::recordOutboxPublished);
        log.info("События outbox опубликованы: count={}", count);
    }
}
