package ru.example.cashback_service_practice.cashback.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.example.cashback_service_practice.cashback.entity.CashbackRule;

import java.util.Optional;

/** Хранилище правил начисления. */
public interface CashbackRuleRepository extends JpaRepository<CashbackRule, Long> {
    /** Ищет активное правило для сочетания категории и промокода. */
    Optional<CashbackRule> findFirstByCategoryAndPromoCodeAndActiveTrue(String category, String promoCode);

    /** Ищет активное правило для промокода без категории. */
    Optional<CashbackRule> findFirstByPromoCodeAndCategoryIsNullAndActiveTrue(String promoCode);

    /** Ищет активное правило для категории без промокода. */
    Optional<CashbackRule> findFirstByCategoryAndPromoCodeIsNullAndActiveTrue(String category);
}
