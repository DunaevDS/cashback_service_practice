package ru.example.cashback_service_practice.cashback.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;

/** Хранилище балансов пользователей. */
@Repository
public class WalletJdbcRepository {
    private final JdbcTemplate jdbc;

    /** Подключает шаблон JDBC основной базы данных. */
    public WalletJdbcRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Атомарно добавляет сумму к балансу, создавая кошелёк при необходимости. */
    public void addToBalance(String userId, BigDecimal amount) {
        jdbc.update("""
                INSERT INTO wallets (user_id, balance, updated_at) VALUES (?, ?, now())
                ON CONFLICT (user_id) DO UPDATE
                SET balance = wallets.balance + EXCLUDED.balance, updated_at = now()
                """, userId, amount);
    }
}
