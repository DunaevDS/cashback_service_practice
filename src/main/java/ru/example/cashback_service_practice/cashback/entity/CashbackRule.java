package ru.example.cashback_service_practice.cashback.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;

/** Правило начисления кешбэка по категории, промокоду или их сочетанию. */
@Entity
@Table(name = "cashback_rules")
public class CashbackRule {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 64)
    private String category;

    @Column(name = "promo_code", length = 64)
    private String promoCode;

    @Column(nullable = false, precision = 9, scale = 4)
    private BigDecimal percent;

    @Column(nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Создаёт экземпляр для JPA. */
    protected CashbackRule() {
    }

    /** Создаёт активное правило. */
    public static CashbackRule create(String category, String promoCode, BigDecimal percent) {
        CashbackRule rule = new CashbackRule();
        rule.category = category;
        rule.promoCode = promoCode;
        rule.updatePercentAndActivate(percent);
        return rule;
    }

    /** Устанавливает процент и активирует правило. */
    public void updatePercentAndActivate(BigDecimal percent) {
        this.percent = percent;
        this.active = true;
    }

    /** Деактивирует правило без удаления. */
    public void deactivate() {
        this.active = false;
    }

    /** Проставляет даты создания и изменения. */
    @PrePersist
    private void onCreate() {
        createdAt = Instant.now();
        updatedAt = createdAt;
    }

    /** Проставляет дату изменения. */
    @PreUpdate
    private void onUpdate() {
        updatedAt = Instant.now();
    }

    /** Возвращает идентификатор. */
    public Long getId() { return id; }

    /** Возвращает категорию. */
    public String getCategory() { return category; }

    /** Возвращает промокод. */
    public String getPromoCode() { return promoCode; }

    /** Возвращает процент. */
    public BigDecimal getPercent() { return percent; }

    /** Проверяет, активно ли правило. */
    public boolean isActive() { return active; }

    /** Возвращает дату создания. */
    public Instant getCreatedAt() { return createdAt; }

    /** Возвращает дату изменения. */
    public Instant getUpdatedAt() { return updatedAt; }
}
