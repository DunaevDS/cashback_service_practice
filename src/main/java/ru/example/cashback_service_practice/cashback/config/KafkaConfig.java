package ru.example.cashback_service_practice.cashback.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;
import ru.example.cashback_service_practice.cashback.exception.InvalidAnalyticsEventException;
import ru.example.cashback_service_practice.cashback.exception.InvalidPurchaseEventException;

/**
 * Объявляет топики и общую политику повторов и DLT.
 *
 * <p>Решение: невалидные события не ретраятся и сразу отправляются в {@code <topic>.DLT};
 * временные ошибки — 3 повтора с задержкой 500 мс, затем DLT, чтобы «ядовитое» сообщение не
 * блокировало партицию. Топики объявляются бинами NewTopic, чтобы не зависеть от auto-create.
 * Автоматического replay из DLT нет — разбор и повтор выполняются вручную.</p>
 */
@Configuration(proxyBeanMethods = false)
public class KafkaConfig {
    /** Объявляет входной топик покупок. */
    @Bean
    NewTopic purchasesTopic(@Value("${cashback.kafka.purchases-topic:purchases}") String name) {
        return topic(name);
    }

    /** Объявляет топик событий пополнения баланса. */
    @Bean
    NewTopic balanceCreditsTopic(@Value("${cashback.kafka.balance-credits-topic:balance-credits}") String name) {
        return topic(name);
    }

    /** Объявляет топик аналитики начислений. */
    @Bean
    NewTopic cashbackAnalyticsTopic(@Value("${cashback.kafka.analytics-topic:cashback-analytics}") String name) {
        return topic(name);
    }

    /** Объявляет DLT покупок с тем же количеством партиций. */
    @Bean
    NewTopic purchasesDltTopic(@Value("${cashback.kafka.purchases-topic:purchases}") String name) {
        return topic(name + ".DLT");
    }

    /** Объявляет DLT аналитики, не полагаясь на автоматическое создание топиков. */
    @Bean
    NewTopic cashbackAnalyticsDltTopic(@Value("${cashback.kafka.analytics-topic:cashback-analytics}") String name) {
        return topic(name + ".DLT");
    }

    /** Настраивает три повтора и отправку в DLT с сохранением номера партиции. */
    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> kafkaTemplate) {
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(kafkaTemplate,
                (record, exception) -> new TopicPartition(record.topic() + ".DLT", record.partition()));
        recoverer.setFailIfSendResultIsError(true);
        DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, new FixedBackOff(500L, 3L));
        handler.addNotRetryableExceptions(InvalidPurchaseEventException.class, InvalidAnalyticsEventException.class);
        return handler;
    }

    /** Создаёт описание топика с тремя партициями и одной репликой. */
    private static NewTopic topic(String name) {
        return TopicBuilder.name(name).partitions(3).replicas(1).build();
    }
}
