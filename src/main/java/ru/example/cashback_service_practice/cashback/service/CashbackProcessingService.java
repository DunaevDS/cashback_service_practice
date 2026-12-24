package ru.example.cashback_service_practice.cashback.service;

import org.springframework.stereotype.Service;
import ru.example.cashback_service_practice.cashback.domain.ProcessingOutcome;
import ru.example.cashback_service_practice.cashback.domain.PurchaseEvent;
import ru.example.cashback_service_practice.cashback.rules.CashbackRuleView;
import ru.example.cashback_service_practice.cashback.rules.RuleService;

/** Подбирает правило перед началом транзакции начисления. */
@Service
public class CashbackProcessingService {
    private final RuleService ruleService;
    private final AccrualTransactionalService transactionalService;

    /** Подключает подбор правил и транзакционный сервис. */
    public CashbackProcessingService(RuleService ruleService, AccrualTransactionalService transactionalService) {
        this.ruleService = ruleService;
        this.transactionalService = transactionalService;
    }

    /** Определяет правило и передаёт покупку на начисление. */
    public ProcessingOutcome process(PurchaseEvent event) {
        CashbackRuleView rule = ruleService.resolve(event.category(), event.promoCode()).orElse(null);
        return transactionalService.accrue(event, rule);
    }
}
