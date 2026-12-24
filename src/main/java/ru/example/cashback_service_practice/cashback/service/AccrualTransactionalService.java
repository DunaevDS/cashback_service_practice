package ru.example.cashback_service_practice.cashback.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.example.cashback_service_practice.cashback.domain.ProcessingOutcome;
import ru.example.cashback_service_practice.cashback.domain.PurchaseEvent;
import ru.example.cashback_service_practice.cashback.event.AccrualCreatedEvent;
import ru.example.cashback_service_practice.cashback.event.BalanceCreditedEvent;
import ru.example.cashback_service_practice.cashback.outbox.OutboxService;
import ru.example.cashback_service_practice.cashback.repository.AccrualJdbcRepository;
import ru.example.cashback_service_practice.cashback.repository.AccrualJdbcRepository.AccrualRecord;
import ru.example.cashback_service_practice.cashback.repository.WalletJdbcRepository;
import ru.example.cashback_service_practice.cashback.rules.CashbackRuleView;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Атомарно фиксирует начисление, кошелёк и исходящие события.
 *
 * <p>Решение: журнал, баланс и outbox пишутся в одной транзакции PostgreSQL, поэтому деньги и
 * события не могут разойтись без распределённой транзакции. Дубль по purchase_id выходит с
 * DUPLICATE без изменений; событие без правила фиксируется как NO_RULE без баланса и outbox.</p>
 */
@Service
public class AccrualTransactionalService {
    private static final BigDecimal ZERO_MONEY = BigDecimal.ZERO.setScale(2);

    private final CashbackCalculator calculator;
    private final AccrualJdbcRepository accrualRepository;
    private final WalletJdbcRepository walletRepository;
    private final OutboxService outbox;
    private final String balanceTopic;
    private final String analyticsTopic;

    /** Подключает компоненты начисления и имена исходящих топиков. */
    public AccrualTransactionalService(CashbackCalculator calculator, AccrualJdbcRepository accrualRepository,
                                       WalletJdbcRepository walletRepository, OutboxService outbox,
                                       @Value("${cashback.kafka.balance-credits-topic:balance-credits}") String balanceTopic,
                                       @Value("${cashback.kafka.analytics-topic:cashback-analytics}") String analyticsTopic) {
        this.calculator = calculator;
        this.accrualRepository = accrualRepository;
        this.walletRepository = walletRepository;
        this.outbox = outbox;
        this.balanceTopic = balanceTopic;
        this.analyticsTopic = analyticsTopic;
    }

    /** Обрабатывает покупку один раз по уникальному purchase_id. */
    @Transactional
    public ProcessingOutcome accrue(PurchaseEvent event, CashbackRuleView rule) {
        ProcessingOutcome outcome = rule == null ? ProcessingOutcome.NO_RULE : ProcessingOutcome.ACCRUED;
        BigDecimal percent = rule == null ? BigDecimal.ZERO : rule.percent();
        BigDecimal cashback = rule == null ? ZERO_MONEY : calculator.calculate(event.amount(), percent);
        if (!accrualRepository.insertIfAbsent(new AccrualRecord(event.purchaseId(), event.userId(), event.amount(),
                event.category(), event.promoCode(), percent, cashback, outcome.name(), event.occurredAt()))) {
            return ProcessingOutcome.DUPLICATE;
        }
        if (outcome == ProcessingOutcome.ACCRUED) {
            walletRepository.addToBalance(event.userId(), cashback);
            enqueueEvents(event, percent, cashback);
        }
        return outcome;
    }

    /** Записывает в outbox независимые события о балансе и начислении. */
    private void enqueueEvents(PurchaseEvent event, BigDecimal percent, BigDecimal cashback) {
        Instant createdAt = Instant.now();
        UUID balanceEventId = UUID.randomUUID();
        UUID accrualEventId = UUID.randomUUID();
        outbox.enqueue(balanceEventId, "WALLET", event.userId(), "BalanceCredited", balanceTopic, event.userId(),
                new BalanceCreditedEvent(balanceEventId, event.purchaseId(), event.userId(), cashback, "RUB",
                        event.occurredAt(), createdAt));
        outbox.enqueue(accrualEventId, "ACCRUAL", event.purchaseId(), "AccrualCreated", analyticsTopic,
                event.purchaseId(), new AccrualCreatedEvent(accrualEventId, event.purchaseId(), event.userId(),
                        event.amount(), event.category(), event.promoCode(), percent, cashback, event.occurredAt(), createdAt));
    }
}
