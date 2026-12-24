package ru.example.cashback_service_practice.auth.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;

/** Хранит учётную запись пользователя. */
@Entity
@Table(name = "users")
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 64)
    private String username;

    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;

    @Column(nullable = false, length = 32)
    private String role;

    @Column(nullable = false)
    private boolean enabled;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Создаёт пустую сущность для JPA. */
    protected User() {
    }

    /** Создаёт активного пользователя с заданной ролью и хешем пароля. */
    public static User create(String username, String passwordHash, String role) {
        User user = new User();
        user.username = username;
        user.passwordHash = passwordHash;
        user.role = role;
        user.enabled = true;
        return user;
    }

    /** Устанавливает время создания перед сохранением. */
    @PrePersist
    private void initializeCreatedAt() {
        createdAt = Instant.now();
    }

    /** Возвращает идентификатор пользователя. */
    public Long getId() {
        return id;
    }

    /** Возвращает имя пользователя. */
    public String getUsername() {
        return username;
    }

    /** Возвращает хеш пароля. */
    public String getPasswordHash() {
        return passwordHash;
    }

    /** Возвращает роль пользователя. */
    public String getRole() {
        return role;
    }

    /** Показывает, активна ли учётная запись. */
    public boolean isEnabled() {
        return enabled;
    }

    /** Возвращает время создания учётной записи. */
    public Instant getCreatedAt() {
        return createdAt;
    }
}
