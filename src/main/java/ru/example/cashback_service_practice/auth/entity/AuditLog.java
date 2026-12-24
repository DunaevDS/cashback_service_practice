package ru.example.cashback_service_practice.auth.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;

/** Хранит событие аудита аутентификации. */
@Entity
@Table(name = "audit_log")
public class AuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "event_type", nullable = false, length = 64)
    private String eventType;

    @Column(name = "user_id")
    private Long userId;

    @Column(length = 64)
    private String username;

    @Column(columnDefinition = "text")
    private String details;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Создаёт пустую сущность для JPA. */
    protected AuditLog() {
    }

    /** Создаёт запись аудита для указанного события. */
    public AuditLog(String eventType, Long userId, String username, String details) {
        this.eventType = eventType;
        this.userId = userId;
        this.username = username;
        this.details = details;
    }

    /** Устанавливает время события перед сохранением. */
    @PrePersist
    private void initializeCreatedAt() {
        createdAt = Instant.now();
    }

    /** Возвращает идентификатор записи. */
    public Long getId() {
        return id;
    }

    /** Возвращает тип события. */
    public String getEventType() {
        return eventType;
    }

    /** Возвращает идентификатор пользователя, если он известен. */
    public Long getUserId() {
        return userId;
    }

    /** Возвращает имя пользователя, если оно известно. */
    public String getUsername() {
        return username;
    }

    /** Возвращает дополнительные сведения о событии. */
    public String getDetails() {
        return details;
    }

    /** Возвращает время записи события. */
    public Instant getCreatedAt() {
        return createdAt;
    }
}
