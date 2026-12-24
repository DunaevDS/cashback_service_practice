package ru.example.cashback_service_practice.cashback.analytics;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Инициализирует схему аналитики при запуске и периодически повторяет попытку при недоступности ClickHouse.
 *
 * <p>Решение: ClickHouse может подняться позже приложения, поэтому ошибка не роняет сервис,
 * а идемпотентная попытка повторяется по расписанию до успешного создания схемы.</p>
 */
@Component
public class ClickHouseSchemaInitializer implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(ClickHouseSchemaInitializer.class);
    private final ClickHouseAnalyticsRepository repository;
    private final AtomicBoolean schemaReady = new AtomicBoolean(false);

    /** Подключает репозиторий ClickHouse. */
    public ClickHouseSchemaInitializer(ClickHouseAnalyticsRepository repository) {
        this.repository = repository;
    }

    /** Пытается создать схему сразу после старта, не блокируя запуск сервиса при ошибке. */
    @Override
    public void run(ApplicationArguments args) {
        ensureSchema();
    }

    /** Повторяет инициализацию по расписанию, пока схема не будет успешно создана. */
    @Scheduled(fixedDelayString = "${cashback.clickhouse.schema-retry-interval:5000ms}",
            initialDelayString = "${cashback.clickhouse.schema-retry-interval:5000ms}")
    public void retrySchema() {
        if (!schemaReady.get()) {
            ensureSchema();
        }
    }

    /** Выполняет идемпотентное создание схемы и запоминает успешный результат. */
    private void ensureSchema() {
        try {
            repository.initSchema();
            if (schemaReady.compareAndSet(false, true)) {
                log.info("Схема аналитики ClickHouse готова");
            }
        } catch (RuntimeException ex) {
            log.error("Не удалось инициализировать схему ClickHouse, повтор через интервал", ex);
        }
    }
}
