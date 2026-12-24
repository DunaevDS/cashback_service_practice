package ru.example.cashback_service_practice.auth.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.NoTransactionException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import ru.example.cashback_service_practice.auth.entity.AuditLog;
import ru.example.cashback_service_practice.auth.repository.AuditLogRepository;

/**
 * Записывает события аудита независимо от транзакции вызывающего сценария.
 *
 * <p>Решение: {@code REQUIRES_NEW} — запись аудита должна сохраняться, даже если основной сценарий
 * завершился ошибкой или откатом (например, LOGIN_FAILED). Сбой аудита логируется и не ломает
 * аутентификацию. Отдельный бин нужен, чтобы вызов проходил через Spring-прокси и транзакция
 * действительно открывалась новая.</p>
 */
@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);
    private static final int MAX_USERNAME_LENGTH = 64;

    private final AuditLogRepository repository;

    /** Подключает репозиторий журнала аудита. */
    public AuditService(AuditLogRepository repository) {
        this.repository = repository;
    }

    /** Сохраняет событие в новой транзакции и откатывает её при ошибке записи. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(String eventType, Long userId, String username, String details) {
        try {
            repository.saveAndFlush(new AuditLog(eventType, userId, fitUsername(username), details));
        } catch (RuntimeException exception) {
            markRollbackOnly();
            log.error("Failed to persist auth audit event {}", eventType, exception);
        }
    }

    /** Помечает транзакцию аудита на откат вместо попытки её зафиксировать после сбоя. */
    private void markRollbackOnly() {
        try {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        } catch (NoTransactionException ignored) {
            // При прямом вызове без прокси транзакции метода нет.
        }
    }

    /** Ограничивает имя длиной столбца без разрыва суррогатной пары. */
    private String fitUsername(String username) {
        if (username == null || username.codePointCount(0, username.length()) <= MAX_USERNAME_LENGTH) {
            return username;
        }
        return username.substring(0, username.offsetByCodePoints(0, MAX_USERNAME_LENGTH));
    }
}
