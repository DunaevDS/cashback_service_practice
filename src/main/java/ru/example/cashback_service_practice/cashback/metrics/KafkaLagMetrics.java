package ru.example.cashback_service_practice.cashback.metrics;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.ListOffsetsResult;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Измеряет отставание группы обработки покупок по партициям Kafka.
 *
 * <p>Решение: AdminClient раз в 5 секунд сравнивает latest offset с committed offset группы и
 * публикует Gauge на каждую партицию. Компромисс: без committed offset лаг считается от нуля
 * (может быть завышен), при ошибке опроса остаётся последнее значение. Для больших кластеров
 * предпочтительнее Kafka Exporter/Burrow, чтобы не опрашивать брокер с каждого экземпляра.</p>
 */
@Component
@ConditionalOnProperty(prefix = "cashback.metrics.kafka-lag", name = "enabled", havingValue = "true",
        matchIfMissing = true)
public class KafkaLagMetrics {
    private static final Logger log = LoggerFactory.getLogger(KafkaLagMetrics.class);

    private final MeterRegistry registry;
    private final String topic;
    private final String group;
    private final AdminClient admin;
    private final Map<TopicPartition, AtomicLong> lags = new ConcurrentHashMap<>();

    /** Создаёт отдельный Kafka AdminClient для запросов метрик. */
    public KafkaLagMetrics(MeterRegistry registry,
                           @Value("${spring.kafka.bootstrap-servers}") String bootstrapServers,
                           @Value("${cashback.kafka.purchases-topic:purchases}") String topic,
                           @Value("${cashback.kafka.consumer-group:cashback-service}") String group) {
        this.registry = registry;
        this.topic = topic;
        this.group = group;
        this.admin = AdminClient.create(Map.of(
                AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers,
                AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, 5_000,
                AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, 5_000));
    }

    /** Получает смещения из брокера и обновляет gauge для каждой партиции. */
    @Scheduled(fixedDelayString = "${cashback.metrics.kafka-lag.refresh-interval:5000ms}",
            initialDelayString = "${cashback.metrics.kafka-lag.initial-delay:3000ms}")
    public void refresh() {
        try {
            TopicDescription description = admin.describeTopics(List.of(topic)).allTopicNames()
                    .get(5, TimeUnit.SECONDS).get(topic);
            Map<TopicPartition, OffsetSpec> requests = new HashMap<>();
            description.partitions().forEach(partition ->
                    requests.put(new TopicPartition(topic, partition.partition()), OffsetSpec.latest()));
            Map<TopicPartition, ListOffsetsResult.ListOffsetsResultInfo> latest = admin.listOffsets(requests)
                    .all().get(5, TimeUnit.SECONDS);
            Map<TopicPartition, OffsetAndMetadata> committed = admin.listConsumerGroupOffsets(group)
                    .partitionsToOffsetAndMetadata().get(5, TimeUnit.SECONDS);
            latest.forEach((partition, end) -> {
                OffsetAndMetadata offset = committed.get(partition);
                lags.computeIfAbsent(partition, this::registerGauge)
                        .set(calculateLag(end.offset(), offset == null ? null : offset.offset()));
            });
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("Обновление метрик Kafka lag прервано: topic={}, group={}", topic, group);
        } catch (Exception ex) {
            log.warn("Не удалось обновить Kafka lag: topic={}, group={}, error={}", topic, group, ex.toString());
        }
    }

    /** Считает отставание, трактуя отсутствие коммита как нулевое смещение. */
    static long calculateLag(long endOffset, Long committedOffset) {
        return Math.max(0, endOffset - (committedOffset == null ? 0 : committedOffset));
    }

    /** Регистрирует gauge один раз при обнаружении партиции. */
    private AtomicLong registerGauge(TopicPartition partition) {
        AtomicLong value = new AtomicLong();
        Gauge.builder("cashback.kafka.consumer.lag", value, AtomicLong::get)
                .tags("topic", partition.topic(), "partition", Integer.toString(partition.partition()), "group", group)
                .register(registry);
        return value;
    }

    /** Закрывает Kafka AdminClient при остановке приложения. */
    @PreDestroy
    void close() {
        admin.close(Duration.ofSeconds(5));
    }
}
