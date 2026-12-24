package ru.example.cashback_service_practice;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Точка входа сервиса кешбэка.
 * Включает планировщик для outbox-релея и сбора метрики лага Kafka.
 */
@SpringBootApplication
@EnableScheduling
public class CashbackServicePracticeApplication {

    /**
     * Запускает Spring Boot приложение.
     *
     * @param args аргументы командной строки
     */
    public static void main(String[] args) {
        SpringApplication.run(CashbackServicePracticeApplication.class, args);
    }
}
