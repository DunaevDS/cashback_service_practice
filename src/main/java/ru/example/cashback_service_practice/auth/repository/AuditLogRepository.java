package ru.example.cashback_service_practice.auth.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.example.cashback_service_practice.auth.entity.AuditLog;

import java.util.List;

/** Предоставляет доступ к журналу аудита. */
public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {

    /** Возвращает события по имени пользователя, начиная с последних. */
    List<AuditLog> findByUsernameOrderByCreatedAtDesc(String username);
}
