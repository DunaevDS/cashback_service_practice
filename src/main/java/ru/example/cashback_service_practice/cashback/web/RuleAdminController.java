package ru.example.cashback_service_practice.cashback.web;

import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ru.example.cashback_service_practice.cashback.rules.RuleAdminService;
import ru.example.cashback_service_practice.cashback.rules.RuleRequest;
import ru.example.cashback_service_practice.cashback.rules.RuleResponse;

import java.util.List;

/** Предоставляет административные операции над правилами кешбэка. */
@RestController
@RequestMapping("/api/admin/rules")
@PreAuthorize("hasRole('ADMIN')")
public class RuleAdminController {
    private final RuleAdminService service;

    /** Подключает сервис управления правилами. */
    public RuleAdminController(RuleAdminService service) {
        this.service = service;
    }

    /** Создаёт или обновляет правило. */
    @PostMapping
    public RuleResponse upsert(@Valid @RequestBody RuleRequest request) {
        return service.upsert(request);
    }

    /** Возвращает список правил, включая неактивные. */
    @GetMapping
    public List<RuleResponse> list() {
        return service.list();
    }

    /** Деактивирует указанное правило. */
    @DeleteMapping("/{id}")
    public RuleResponse deactivate(@PathVariable("id") Long id) {
        return service.deactivate(id);
    }
}
