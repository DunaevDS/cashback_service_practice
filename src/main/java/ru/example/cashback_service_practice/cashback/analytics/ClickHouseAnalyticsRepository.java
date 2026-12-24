package ru.example.cashback_service_practice.cashback.analytics;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.stereotype.Repository;
import ru.example.cashback_service_practice.cashback.event.AccrualCreatedEvent;

import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Записывает начисления и строит отчёты через отдельный пул ClickHouse.
 *
 * <p>Решение: аналитика вынесена в ClickHouse отдельным Kafka-потоком и отдельным Hikari-пулом,
 * чтобы агрегации не нагружали транзакционный PostgreSQL. {@code ReplacingMergeTree} с
 * {@code ORDER BY purchase_id} схлопывает дубли at-least-once, отчёты читают {@code FINAL} и
 * фильтруют по пользователю на стороне SQL. {@code FINAL} дороже обычного чтения, поэтому при
 * больших объёмах нужны материализованные представления и партиционирование по дате. Схема
 * создаётся приложением, так как отдельный мигратор ClickHouse не используется.</p>
 */
@Repository
public class ClickHouseAnalyticsRepository {
    private static final DateTimeFormatter UTC_MILLIS = DateTimeFormatter
            .ofPattern("uuuu-MM-dd HH:mm:ss.SSS", Locale.ROOT).withZone(ZoneOffset.UTC);

    private final HikariDataSource dataSource;

    /** Создаёт приватный пул, не затрагивающий автоконфигурацию PostgreSQL. */
    public ClickHouseAnalyticsRepository(
            @Value("${cashback.clickhouse.url:jdbc:ch://localhost:8123/default}") String url,
            @Value("${cashback.clickhouse.username:default}") String username,
            @Value("${cashback.clickhouse.password:}") String password,
            @Value("${cashback.clickhouse.pool-size:5}") int poolSize) {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(url);
        config.setUsername(username);
        config.setPassword(password);
        config.setMaximumPoolSize(poolSize);
        config.setPoolName("clickhouse-analytics");
        config.setConnectionTimeout(5_000);
        config.setInitializationFailTimeout(-1);
        dataSource = new HikariDataSource(config);
    }

    /** Идемпотентно создаёт базу и таблицу аналитики. */
    public void initSchema() {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE IF NOT EXISTS cashback");
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS cashback.accruals (
                        event_id String,
                        purchase_id String,
                        user_id String,
                        purchase_amount Decimal(19,2),
                        category LowCardinality(String),
                        promo_code LowCardinality(String),
                        percent Decimal(9,4),
                        cashback_amount Decimal(19,2),
                        accrued_at DateTime64(3, 'UTC'),
                        ingested_at DateTime64(3, 'UTC') DEFAULT now64(3)
                    ) ENGINE = ReplacingMergeTree(ingested_at) ORDER BY purchase_id
                    """);
        } catch (SQLException ex) {
            throw new DataAccessResourceFailureException("Не удалось создать схему аналитики ClickHouse", ex);
        }
    }

    /** Добавляет начисление; повторные доставки схлопываются по purchase_id. */
    public void insert(AccrualCreatedEvent event) {
        String sql = """
                INSERT INTO cashback.accruals (event_id, purchase_id, user_id, purchase_amount, category, promo_code,
                                              percent, cashback_amount, accrued_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, toDateTime64(?, 3, 'UTC'))
                """;
        try (var connection = dataSource.getConnection(); var statement = connection.prepareStatement(sql)) {
            statement.setString(1, event.eventId().toString());
            statement.setString(2, event.purchaseId());
            statement.setString(3, event.userId());
            statement.setBigDecimal(4, event.purchaseAmount());
            statement.setString(5, event.category());
            statement.setString(6, event.promoCode() == null ? "" : event.promoCode());
            statement.setBigDecimal(7, event.percent());
            statement.setBigDecimal(8, event.cashbackAmount());
            statement.setString(9, UTC_MILLIS.format(event.accruedAt()));
            statement.executeUpdate();
        } catch (SQLException ex) {
            throw new DataAccessResourceFailureException("Не удалось записать начисление в ClickHouse", ex);
        }
    }

    /** Группирует уникальные начисления по категориям за полуоткрытый период. */
    public List<AccrualReportRow> report(Instant from, Instant to, String userId) {
        String sql = """
                SELECT category, count() AS purchase_count, sum(cashback_amount) AS cashback_total
                FROM cashback.accruals FINAL
                WHERE accrued_at >= toDateTime64('%s', 3, 'UTC') AND accrued_at < toDateTime64('%s', 3, 'UTC')
                %s
                GROUP BY category ORDER BY cashback_total DESC
                """.formatted(UTC_MILLIS.format(from), UTC_MILLIS.format(to), userId == null ? "" : "AND user_id = ?");
        try (var connection = dataSource.getConnection(); var statement = connection.prepareStatement(sql)) {
            if (userId != null) {
                statement.setString(1, userId);
            }
            List<AccrualReportRow> rows = new ArrayList<>();
            try (var result = statement.executeQuery()) {
                while (result.next()) {
                    rows.add(new AccrualReportRow(result.getString("category"), result.getLong("purchase_count"),
                            result.getBigDecimal("cashback_total")));
                }
            }
            return rows;
        } catch (SQLException ex) {
            throw new DataAccessResourceFailureException("Не удалось получить отчёт из ClickHouse", ex);
        }
    }

    /** Закрывает приватный пул ClickHouse при остановке приложения. */
    @PreDestroy
    void close() {
        dataSource.close();
    }
}
