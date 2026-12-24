package ru.example.cashback_service_practice.support;

import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;

/**
 * Базовый класс интеграционных тестов: один раз на JVM поднимает контейнеры PostgreSQL, Redis,
 * Kafka и ClickHouse и подключает Spring Boot к ним через динамические свойства.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureObservability
public abstract class AbstractIntegrationTest {

    /** Контейнер PostgreSQL с БД cashback. */
    protected static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("cashback")
            .withUsername("cashback")
            .withPassword("cashback");

    /** Контейнер Redis для refresh-токенов и кэша правил. */
    protected static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine"))
            .withExposedPorts(6379)
            .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*\\s", 1)
                    .withStartupTimeout(Duration.ofSeconds(60)));

    /**
     * Контейнер Kafka в KRaft-режиме. Переопределяем KAFKA_LISTENERS без явного 0.0.0.0: в образе apache/kafka:3.9.0
     * валидация KafkaConfig отклоняет такой адрес в слушателях, не входящих в advertised.listeners.
     */
    protected static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse("apache/kafka:3.9.0"))
            .withEnv("KAFKA_LISTENERS", "PLAINTEXT://:9092,BROKER://:9093,CONTROLLER://:9094");

    /** Контейнер ClickHouse для аналитического хранилища начислений. */
    protected static final GenericContainer<?> CLICKHOUSE =
            new GenericContainer<>(DockerImageName.parse("clickhouse/clickhouse-server:24.8-alpine"))
                    .withExposedPorts(8123)
                    .withEnv("CLICKHOUSE_SKIP_USER_SETUP", "1")
                    .waitingFor(Wait.forHttp("/ping").forPort(8123).forStatusCode(200)
                            .withStartupTimeout(Duration.ofMinutes(3)));

    static {
        POSTGRES.start();
        REDIS.start();
        KAFKA.start();
        CLICKHOUSE.start();
    }

    /** Конструктор для наследников. */
    protected AbstractIntegrationTest() {
    }

    /** Регистрирует адреса контейнеров и тестовые параметры приложения как динамические свойства. */
    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");

        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));

        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);

        registry.add("cashback.clickhouse.url",
                () -> "jdbc:ch://" + CLICKHOUSE.getHost() + ":" + CLICKHOUSE.getMappedPort(8123) + "/default");
        registry.add("cashback.clickhouse.username", () -> "default");
        registry.add("cashback.clickhouse.password", () -> "");

        registry.add("cashback.admin.username", () -> "admin");
        registry.add("cashback.admin.password", () -> "admin12345");

        registry.add("cashback.outbox.poll-interval", () -> "200ms");
        registry.add("cashback.outbox.initial-delay", () -> "300ms");
        registry.add("cashback.metrics.kafka-lag.refresh-interval", () -> "1000ms");
        registry.add("cashback.metrics.kafka-lag.initial-delay", () -> "500ms");
        registry.add("management.tracing.enabled", () -> "false");
    }
}
