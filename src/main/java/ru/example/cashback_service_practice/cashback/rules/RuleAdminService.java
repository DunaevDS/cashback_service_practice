package ru.example.cashback_service_practice.cashback.rules;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import ru.example.cashback_service_practice.cashback.entity.CashbackRule;
import ru.example.cashback_service_practice.cashback.exception.InvalidRuleException;
import ru.example.cashback_service_practice.cashback.exception.RuleNotFoundException;
import ru.example.cashback_service_practice.cashback.repository.CashbackRuleRepository;

import java.util.List;
import java.util.Objects;

/** Управляет жизненным циклом правил начисления. */
@Service
public class RuleAdminService {
    private final CashbackRuleRepository repository;
    private final RuleService ruleService;

    /** Подключает хранилище и сервис кэширования правил. */
    public RuleAdminService(CashbackRuleRepository repository, RuleService ruleService) {
        this.repository = repository;
        this.ruleService = ruleService;
    }

    /** Создаёт правило или обновляет и активирует существующее. */
    @Transactional
    public RuleResponse upsert(RuleRequest request) {
        String category = RuleService.normalize(request.category());
        String promoCode = RuleService.normalize(request.promoCode());
        if (category == null && promoCode == null) {
            throw new InvalidRuleException("Необходимо указать категорию или промокод");
        }
        if ((category != null && category.length() > 64) || (promoCode != null && promoCode.length() > 64)) {
            throw new InvalidRuleException("Категория и промокод не должны превышать 64 символа");
        }
        CashbackRule rule = repository.findAll().stream()
                .filter(candidate -> Objects.equals(category, RuleService.normalize(candidate.getCategory()))
                        && Objects.equals(promoCode, RuleService.normalize(candidate.getPromoCode())))
                .findFirst().map(existing -> {
                    existing.updatePercentAndActivate(request.percent());
                    return existing;
                })
                .orElseGet(() -> CashbackRule.create(category, promoCode, request.percent()));
        return saveAndEvict(rule);
    }

    /** Возвращает все правила, включая неактивные. */
    @Transactional(readOnly = true)
    public List<RuleResponse> list() {
        return repository.findAll().stream().map(RuleAdminService::toResponse).toList();
    }

    /** Деактивирует правило по идентификатору. */
    @Transactional
    public RuleResponse deactivate(Long id) {
        CashbackRule rule = repository.findById(id).orElseThrow(() -> new RuleNotFoundException(id));
        rule.deactivate();
        return saveAndEvict(rule);
    }

    /** Сохраняет правило и инвалидирует ключ только после успешного коммита. */
    private RuleResponse saveAndEvict(CashbackRule rule) {
        CashbackRule saved = repository.save(rule);
        CashbackRuleView view = RuleService.toView(saved);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                /** Удаляет старое значение после фиксации записи в БД. */
                @Override
                public void afterCommit() {
                    ruleService.evict(view);
                }
            });
        } else {
            ruleService.evict(view);
        }
        return toResponse(saved);
    }

    /** Преобразует сохранённое правило в ответ API. */
    private static RuleResponse toResponse(CashbackRule rule) {
        return new RuleResponse(rule.getId(), rule.getCategory(), rule.getPromoCode(), rule.getPercent(), rule.isActive());
    }
}
