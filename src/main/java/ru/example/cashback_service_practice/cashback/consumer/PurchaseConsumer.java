package ru.example.cashback_service_practice.cashback.consumer;

import io.micrometer.core.instrument.Timer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.DataAccessException;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import ru.example.cashback_service_practice.cashback.domain.ProcessingOutcome;
import ru.example.cashback_service_practice.cashback.domain.PurchaseEvent;
import ru.example.cashback_service_practice.cashback.exception.InvalidPurchaseEventException;
import ru.example.cashback_service_practice.cashback.metrics.ProcessingMetrics;
import ru.example.cashback_service_practice.cashback.service.CashbackProcessingService;

import java.util.concurrent.TimeUnit;

/**
 * Принимает события покупок из Kafka.
 *
 * <p>Решение: запись коммитится после успешной обработки (ack-mode record), а ошибки
 * пробрасываются общему обработчику: невалидные события сразу идут в DLT, временные сбои
 * ретраятся. MDC с purchaseId/userId обогащает структурные логи и чистится в finally.</p>
 */
@Component
public class PurchaseConsumer {
    private static final Logger log = LoggerFactory.getLogger(PurchaseConsumer.class);

    private final PurchaseEventParser parser;
    private final CashbackProcessingService service;
    private final ProcessingMetrics metrics;

    /** Подключает парсер, обработчик начислений и метрики. */
    public PurchaseConsumer(PurchaseEventParser parser, CashbackProcessingService service, ProcessingMetrics metrics) {
        this.parser = parser;
        this.service = service;
        this.metrics = metrics;
    }

    /** Обрабатывает запись и передаёт ошибку обработчику Kafka для повторов или DLT. */
    @KafkaListener(topics = "${cashback.kafka.purchases-topic:purchases}",
            groupId = "${cashback.kafka.consumer-group:cashback-service}")
    public void onPurchase(ConsumerRecord<String, String> record) {
        Timer.Sample sample = metrics.start();
        long start = System.nanoTime();
        try {
            PurchaseEvent event = parser.parse(record.value());
            MDC.put("purchaseId", event.purchaseId());
            MDC.put("userId", event.userId());
            ProcessingOutcome outcome = service.process(event);
            metrics.recordOutcome(outcome, sample);
            // purchaseId и userId уже попадают в JSON из MDC, не дублируем их в key-value.
            log.atInfo().addKeyValue("topic", record.topic()).addKeyValue("partition", record.partition())
                    .addKeyValue("offset", record.offset()).addKeyValue("outcome", outcome)
                    .addKeyValue("latencyMs", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start))
                    .log("Покупка обработана");
        } catch (RuntimeException ex) {
            metrics.recordFailure(failureReason(ex), sample, ex);
            throw ex;
        } finally {
            MDC.remove("purchaseId");
            MDC.remove("userId");
        }
    }

    /** Классифицирует ошибку для низкокардинального тега метрики. */
    private static String failureReason(RuntimeException ex) {
        if (ex instanceof InvalidPurchaseEventException) {
            return "invalid_event";
        }
        if (ex instanceof DataAccessException || ex instanceof TransactionException) {
            return "db";
        }
        return "processing";
    }
}
