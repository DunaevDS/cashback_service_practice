package ru.example.cashback_service_practice.cashback.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;

/**
 * Записывает результат обработки покупки в журнал начислений.
 *
 * <p>Решение: PostgreSQL — источник истины для баланса и идемпотентности. Уникальный индекс по
 * purchase_id и {@code ON CONFLICT DO NOTHING} защищают от двойного начисления при гонке
 * параллельных дублей и не переводят транзакцию в rollback-only, в отличие от перехвата
 * DataIntegrityViolationException. Повторный дубль стоит одного дешёвого INSERT.</p>
 */
@Repository
public class AccrualJdbcRepository {
    private final JdbcTemplate jdbc;

    /** Подключает шаблон JDBC основной базы данных. */
    public AccrualJdbcRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Вставляет запись только при первом появлении purchase_id. */
    public boolean insertIfAbsent(AccrualRecord accrual) {
        return jdbc.update("""
                INSERT INTO cashback_accruals (purchase_id, user_id, purchase_amount, category, promo_code,
                                               percent, cashback_amount, status, occurred_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (purchase_id) DO NOTHING
                """, accrual.purchaseId(), accrual.userId(), accrual.purchaseAmount(), accrual.category(),
                accrual.promoCode(), accrual.percent(), accrual.cashbackAmount(), accrual.status(),
                accrual.occurredAt().atOffset(ZoneOffset.UTC)) == 1;
    }

    /** Данные для атомарной вставки записи начисления. */
    public record AccrualRecord(String purchaseId, String userId, BigDecimal purchaseAmount, String category,
                                String promoCode, BigDecimal percent, BigDecimal cashbackAmount, String status,
                                Instant occurredAt) {
    }
}
