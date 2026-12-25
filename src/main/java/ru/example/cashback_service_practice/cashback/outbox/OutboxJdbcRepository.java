package ru.example.cashback_service_practice.cashback.outbox;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

/** Управляет строками transactional outbox в PostgreSQL. */
@Repository
public class OutboxJdbcRepository {
    private final JdbcTemplate jdbc;

    /** Подключает шаблон JDBC основной базы данных. */
    public OutboxJdbcRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Вставляет событие с телом JSONB в текущей транзакции. */
    public void insert(OutboxMessage message) {
        jdbc.update("""
                INSERT INTO outbox_events (event_id, aggregate_type, aggregate_id, event_type, topic,
                                           partition_key, payload, trace_parent)
                VALUES (?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?)
                """, message.eventId(), message.aggregateType(), message.aggregateId(), message.eventType(),
                message.topic(), message.partitionKey(), message.payloadJson(), message.traceParent());
    }

    /** Захватывает пакет готовых к отправке строк, пропуская занятые другими обработчиками. */
    public List<OutboxRow> lockUnsent(int batchSize) {
        return jdbc.query("""
                SELECT id, event_id, aggregate_type, aggregate_id, event_type, topic, partition_key,
                       payload::text AS payload, trace_parent
                FROM outbox_events
                WHERE sent_at IS NULL AND next_attempt_at <= now()
                ORDER BY id LIMIT ? FOR UPDATE SKIP LOCKED
                """, (rs, rowNum) -> new OutboxRow(rs.getLong("id"), rs.getObject("event_id", UUID.class),
                rs.getString("aggregate_type"), rs.getString("aggregate_id"), rs.getString("event_type"),
                rs.getString("topic"), rs.getString("partition_key"), rs.getString("payload"),
                rs.getString("trace_parent")), batchSize);
    }

    /** Увеличивает счётчик неудач и откладывает повтор с линейно растущей задержкой до 12 секунд. */
    public void markFailed(List<Long> ids) {
        if (ids.isEmpty()) {
            return;
        }
        jdbc.batchUpdate("""
                UPDATE outbox_events
                SET attempts = attempts + 1,
                    next_attempt_at = now() + (LEAST(attempts + 1, 6) * INTERVAL '2 seconds')
                WHERE id = ? AND sent_at IS NULL
                """, ids, ids.size(), (statement, id) -> statement.setLong(1, id));
    }

    /** Отмечает подтверждённые Kafka события как отправленные одним JDBC-батчем. */
    public void markSent(List<Long> ids) {
        if (!ids.isEmpty()) {
            jdbc.batchUpdate("UPDATE outbox_events SET sent_at = now() WHERE id = ?", ids,
                    ids.size(), (statement, id) -> statement.setLong(1, id));
        }
    }
}
