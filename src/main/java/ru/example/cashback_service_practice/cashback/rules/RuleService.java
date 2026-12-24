package ru.example.cashback_service_practice.cashback.rules;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import ru.example.cashback_service_practice.cashback.entity.CashbackRule;
import ru.example.cashback_service_practice.cashback.repository.CashbackRuleRepository;

import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Подбирает активное правило с использованием кэша Redis.
 *
 * <p>Решение: PostgreSQL — источник истины, Redis — cache-aside с TTL 10 минут и негативным
 * кэшем. Приоритет: комбинация «промокод + категория» → промокод → категория. При недоступности
 * Redis правило читается из PostgreSQL, чтобы покупки продолжали обрабатываться. Изменения
 * удаляют точные ключи; гонка «старое правило из БД записалось после инвалидации» ограничена
 * TTL, версионирование ключей не вводилось ради простоты.</p>
 */
@Service
public class RuleService {
    private static final Logger log = LoggerFactory.getLogger(RuleService.class);
    private static final String NONE = "__NONE__";

    private final CashbackRuleRepository repository;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final Duration ttl;

    /** Подключает репозиторий и кэш с заданным TTL. */
    public RuleService(CashbackRuleRepository repository, StringRedisTemplate redis, ObjectMapper objectMapper,
                       @Value("${cashback.rules.cache-ttl:10m}") Duration ttl) {
        this.repository = repository;
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.ttl = ttl;
    }

    /** Ищет правило в порядке приоритета: комбинация, промокод, категория. */
    public Optional<CashbackRuleView> resolve(String category, String promoCode) {
        String normalizedCategory = normalize(category);
        String normalizedPromo = normalize(promoCode);
        if (normalizedPromo != null) {
            if (normalizedCategory != null) {
                Optional<CashbackRuleView> combo = resolveKey(key(normalizedCategory, normalizedPromo),
                        () -> repository.findFirstByCategoryAndPromoCodeAndActiveTrue(normalizedCategory, normalizedPromo));
                if (combo.isPresent()) {
                    return combo;
                }
            }
            Optional<CashbackRuleView> promo = resolveKey(key(null, normalizedPromo),
                    () -> repository.findFirstByPromoCodeAndCategoryIsNullAndActiveTrue(normalizedPromo));
            if (promo.isPresent()) {
                return promo;
            }
        }
        return normalizedCategory == null ? Optional.empty() : resolveKey(key(normalizedCategory, null),
                () -> repository.findFirstByCategoryAndPromoCodeIsNullAndActiveTrue(normalizedCategory));
    }

    /** Удаляет запись кэша для правила. */
    public void evict(CashbackRuleView rule) {
        evict(rule.category(), rule.promoCode());
    }

    /** Удаляет только точный ключ цели, не затрагивая другие правила. */
    public void evict(String category, String promoCode) {
        String normalizedCategory = normalize(category);
        String normalizedPromo = normalize(promoCode);
        if (normalizedCategory != null || normalizedPromo != null) {
            try {
                redis.delete(key(normalizedCategory, normalizedPromo));
            } catch (RuntimeException ex) {
                log.warn("Не удалось удалить правило из Redis: {}", ex.getClass().getSimpleName());
            }
        }
    }

    /** Читает кэш, а при промахе загружает правило из БД и заполняет кэш. */
    private Optional<CashbackRuleView> resolveKey(String cacheKey, Supplier<Optional<CashbackRule>> query) {
        try {
            String cached = redis.opsForValue().get(cacheKey);
            if (NONE.equals(cached)) {
                return Optional.empty();
            }
            if (cached != null) {
                CashbackRuleView view = objectMapper.readValue(cached, CashbackRuleView.class);
                if (view != null && view.percent() != null) {
                    return Optional.of(view);
                }
            }
        } catch (JsonProcessingException ex) {
            log.warn("Некорректный JSON правила в Redis: {}", ex.getClass().getSimpleName());
        } catch (RuntimeException ex) {
            log.warn("Не удалось прочитать правило из Redis: {}", ex.getClass().getSimpleName());
            return query.get().map(RuleService::toView);
        }
        Optional<CashbackRuleView> result = query.get().map(RuleService::toView);
        cache(cacheKey, result);
        return result;
    }

    /** Записывает результат поиска, включая отсутствие правила, с одинаковым TTL. */
    private void cache(String cacheKey, Optional<CashbackRuleView> result) {
        try {
            String value = result.isPresent() ? objectMapper.writeValueAsString(result.get()) : NONE;
            redis.opsForValue().set(cacheKey, value, ttl);
        } catch (RuntimeException | JsonProcessingException ex) {
            log.warn("Не удалось записать правило в Redis: {}", ex.getClass().getSimpleName());
        }
    }

    /** Строит ключ для одного вида правила по нормализованным значениям. */
    private static String key(String category, String promoCode) {
        if (category != null && promoCode != null) {
            return "cashback:rule:pc:" + escapeKeyPart(promoCode) + ":" + escapeKeyPart(category);
        }
        return promoCode != null ? "cashback:rule:p:" + promoCode : "cashback:rule:c:" + category;
    }

    /** Экранирует разделитель составного ключа, чтобы разные пары не совпадали. */
    private static String escapeKeyPart(String value) {
        return value.replace("%", "%25").replace(":", "%3A");
    }

    /** Убирает пробелы, унифицирует регистр и заменяет пустое значение на null. */
    static String normalize(String value) {
        String trimmed = value == null ? null : value.trim();
        return trimmed == null || trimmed.isBlank() ? null : trimmed.toUpperCase(Locale.ROOT);
    }

    /** Преобразует сущность правила в данные для расчёта. */
    static CashbackRuleView toView(CashbackRule rule) {
        return new CashbackRuleView(rule.getId(), rule.getCategory(), rule.getPromoCode(), rule.getPercent());
    }
}
