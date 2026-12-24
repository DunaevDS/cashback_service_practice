package ru.example.cashback_service_practice.cashback.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;
import ru.example.cashback_service_practice.cashback.domain.ProcessingOutcome;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Регистрирует результаты, ошибки, задержки обработки и публикации outbox.
 *
 * <p>Решение: только низкокардинальные теги (result/reason/topic), гистограмма для latency и
 * in-process gauge доли ошибок. Gauge сбрасывается при рестарте процесса, поэтому для алертов
 * по окнам нужно использовать rate() счётчиков.</p>
 */
@Component
public class ProcessingMetrics {
    private final MeterRegistry registry;
    private final AtomicLong processedCount = new AtomicLong();
    private final AtomicLong failedCount = new AtomicLong();
    private final Map<ProcessingOutcome, Counter> outcomes = new EnumMap<>(ProcessingOutcome.class);
    private final Map<ProcessingOutcome, Timer> durations = new EnumMap<>(ProcessingOutcome.class);
    private final Map<String, Counter> failures;
    private final Timer errorDuration;

    /** Регистрирует метрики с ограниченным набором значений тегов. */
    public ProcessingMetrics(MeterRegistry registry) {
        this.registry = registry;
        for (ProcessingOutcome outcome : ProcessingOutcome.values()) {
            String result = outcome.name().toLowerCase(Locale.ROOT);
            outcomes.put(outcome, registry.counter("cashback.purchases.processed", "result", result));
            durations.put(outcome, processingTimer(result));
        }
        failures = Map.of("invalid_event", failureCounter("invalid_event"), "db", failureCounter("db"),
                "processing", failureCounter("processing"));
        errorDuration = processingTimer("error");
        Gauge.builder("cashback.processing.error.ratio", this, ProcessingMetrics::errorRatio).register(registry);
    }

    /** Начинает замер времени обработки. */
    public Timer.Sample start() {
        return Timer.start(registry);
    }

    /** Учитывает результат и завершает замер. */
    public void recordOutcome(ProcessingOutcome outcome, Timer.Sample sample) {
        processedCount.incrementAndGet();
        outcomes.get(outcome).increment();
        sample.stop(durations.get(outcome));
    }

    /** Учитывает ошибку и завершает замер без тегов из текста исключения. */
    public void recordFailure(String reason, Timer.Sample sample, Throwable error) {
        failedCount.incrementAndGet();
        (reason == null ? failures.get("processing") : failures.getOrDefault(reason, failures.get("processing")))
                .increment();
        sample.stop(errorDuration);
    }

    /** Учитывает число событий outbox по топику. */
    public void recordOutboxPublished(String topic, int count) {
        registry.counter("cashback.outbox.published", "topic", topic).increment(count);
    }

    /** Возвращает накопленную долю ошибок среди всех попыток обработки. */
    public double errorRatio() {
        double failed = failedCount.get();
        double total = processedCount.get() + failed;
        return total == 0 ? 0 : failed / total;
    }

    /** Создаёт таймер с гистограммой задержек для результата. */
    private Timer processingTimer(String result) {
        return Timer.builder("cashback.purchase.processing").tag("result", result)
                .publishPercentileHistogram().register(registry);
    }

    /** Создаёт счётчик для фиксированной причины ошибки. */
    private Counter failureCounter(String reason) {
        return registry.counter("cashback.purchases.failed", "reason", reason);
    }
}
