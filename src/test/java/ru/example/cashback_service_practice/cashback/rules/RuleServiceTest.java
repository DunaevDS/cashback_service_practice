package ru.example.cashback_service_practice.cashback.rules;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import ru.example.cashback_service_practice.cashback.entity.CashbackRule;
import ru.example.cashback_service_practice.cashback.repository.CashbackRuleRepository;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Модульные тесты выбора правил кешбэка и кеширования в Redis {@link RuleService}.
 */
@ExtendWith(MockitoExtension.class)
class RuleServiceTest {

    private static final Duration TTL = Duration.ofMinutes(10);

    @Mock
    private StringRedisTemplate redis;
    @Mock
    private ValueOperations<String, String> ops;
    @Mock
    private CashbackRuleRepository repository;

    private ObjectMapper objectMapper;
    private RuleService service;

    /** Конструктор по умолчанию для JUnit. */
    RuleServiceTest() {
    }

    /** Создаёт сервис с моками Redis и репозитория, lenient-стаб возвращает ValueOperations. */
    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        lenient().when(redis.opsForValue()).thenReturn(ops);
        service = new RuleService(repository, redis, objectMapper, TTL);
    }

    /** Проверяет приоритет комбо-правила: сначала ключ combo, при промахе пишется JSON с TTL. */
    @Test
    void prefersComboRule() throws Exception {
        CashbackRule comboRule = CashbackRule.create("ELECTRONICS", "ELECTRO20", new BigDecimal("20.0000"));
        when(ops.get("cashback:rule:pc:ELECTRO20:ELECTRONICS")).thenReturn(null);
        when(repository.findFirstByCategoryAndPromoCodeAndActiveTrue("ELECTRONICS", "ELECTRO20"))
                .thenReturn(Optional.of(comboRule));

        Optional<CashbackRuleView> result = service.resolve(" electronics ", " electro20 ");

        assertThat(result).isPresent();
        assertThat(result.get().percent()).isEqualByComparingTo("20");
        ArgumentCaptor<String> jsonCaptor = ArgumentCaptor.forClass(String.class);
        InOrder order = inOrder(ops, repository);
        order.verify(ops).get("cashback:rule:pc:ELECTRO20:ELECTRONICS");
        order.verify(repository).findFirstByCategoryAndPromoCodeAndActiveTrue("ELECTRONICS", "ELECTRO20");
        order.verify(ops).set(eq("cashback:rule:pc:ELECTRO20:ELECTRONICS"), jsonCaptor.capture(), eq(TTL));
        CashbackRuleView cached = objectMapper.readValue(jsonCaptor.getValue(), CashbackRuleView.class);
        assertThat(cached.percent()).isEqualByComparingTo("20");
        verify(repository, never()).findFirstByPromoCodeAndCategoryIsNullAndActiveTrue(anyString());
        verify(repository, never()).findFirstByCategoryAndPromoCodeIsNullAndActiveTrue(anyString());
    }

    /** Проверяет порядок combo -> promo: при негативном кэше combo используется промо-правило. */
    @Test
    void fallsBackToPromoRuleWhenComboAbsent() {
        CashbackRule promoRule = CashbackRule.create(null, "WB15", new BigDecimal("15"));
        when(ops.get("cashback:rule:pc:WB15:ELECTRONICS")).thenReturn("__NONE__");
        when(ops.get("cashback:rule:p:WB15")).thenReturn(null);
        when(repository.findFirstByPromoCodeAndCategoryIsNullAndActiveTrue("WB15"))
                .thenReturn(Optional.of(promoRule));

        Optional<CashbackRuleView> result = service.resolve("ELECTRONICS", "WB15");

        assertThat(result).isPresent();
        assertThat(result.get().percent()).isEqualByComparingTo("15");
        InOrder order = inOrder(ops, repository);
        order.verify(ops).get("cashback:rule:pc:WB15:ELECTRONICS");
        order.verify(ops).get("cashback:rule:p:WB15");
        order.verify(repository).findFirstByPromoCodeAndCategoryIsNullAndActiveTrue("WB15");
        order.verify(ops).set(eq("cashback:rule:p:WB15"), anyString(), eq(TTL));
        verify(repository, never()).findFirstByCategoryAndPromoCodeAndActiveTrue(anyString(), anyString());
        verify(repository, never()).findFirstByCategoryAndPromoCodeIsNullAndActiveTrue(anyString());
    }

    /** Проверяет порядок combo -> promo -> category: если combo и promo пусты, берётся правило категории. */
    @Test
    void fallsBackToCategoryRuleAfterPromoMiss() {
        CashbackRule categoryRule = CashbackRule.create("ELECTRONICS", null, new BigDecimal("5"));
        when(ops.get("cashback:rule:pc:UNKNOWN:ELECTRONICS")).thenReturn("__NONE__");
        when(ops.get("cashback:rule:p:UNKNOWN")).thenReturn("__NONE__");
        when(ops.get("cashback:rule:c:ELECTRONICS")).thenReturn(null);
        when(repository.findFirstByCategoryAndPromoCodeIsNullAndActiveTrue("ELECTRONICS"))
                .thenReturn(Optional.of(categoryRule));

        Optional<CashbackRuleView> result = service.resolve("electronics", "unknown");

        assertThat(result).isPresent();
        assertThat(result.get().percent()).isEqualByComparingTo("5");
        InOrder order = inOrder(ops, repository);
        order.verify(ops).get("cashback:rule:pc:UNKNOWN:ELECTRONICS");
        order.verify(ops).get("cashback:rule:p:UNKNOWN");
        order.verify(ops).get("cashback:rule:c:ELECTRONICS");
        order.verify(repository).findFirstByCategoryAndPromoCodeIsNullAndActiveTrue("ELECTRONICS");
        order.verify(ops).set(eq("cashback:rule:c:ELECTRONICS"), anyString(), eq(TTL));
    }

    /** Проверяет, что без промокода сразу используется правило категории. */
    @Test
    void resolvesCategoryWithoutPromoCode() {
        CashbackRule categoryRule = CashbackRule.create("BOOKS", null, new BigDecimal("7"));
        when(ops.get("cashback:rule:c:BOOKS")).thenReturn(null);
        when(repository.findFirstByCategoryAndPromoCodeIsNullAndActiveTrue("BOOKS"))
                .thenReturn(Optional.of(categoryRule));

        Optional<CashbackRuleView> result = service.resolve("books", null);

        assertThat(result).isPresent();
        assertThat(result.get().percent()).isEqualByComparingTo("7");
        verify(repository, never()).findFirstByCategoryAndPromoCodeAndActiveTrue(any(), any());
        verify(repository, never()).findFirstByPromoCodeAndCategoryIsNullAndActiveTrue(any());
    }

    /** Проверяет попадание в кэш: JSON из Redis возвращается без обращения к репозиторию и записи. */
    @Test
    void returnsRuleFromCacheWithoutRepositoryCall() throws Exception {
        CashbackRuleView cached = new CashbackRuleView(1L, "BOOKS", null, new BigDecimal("7.00"));
        when(ops.get("cashback:rule:c:BOOKS")).thenReturn(objectMapper.writeValueAsString(cached));

        Optional<CashbackRuleView> result = service.resolve("BOOKS", null);

        assertThat(result).contains(cached);
        verifyNoInteractions(repository);
        verify(ops, never()).set(anyString(), anyString(), any(Duration.class));
    }

    /** Проверяет негативный кэш "__NONE__": возвращается пустой результат без запроса в БД. */
    @Test
    void returnsEmptyFromNegativeCacheWithoutRepositoryCall() {
        when(ops.get("cashback:rule:c:UNKNOWN")).thenReturn("__NONE__");

        Optional<CashbackRuleView> result = service.resolve("unknown", null);

        assertThat(result).isEmpty();
        verifyNoInteractions(repository);
        verify(ops, never()).set(anyString(), anyString(), any(Duration.class));
    }

    /** Проверяет, что при недоступности Redis (исключение из opsForValue) выполняется fallback в PostgreSQL. */
    @Test
    void fallsBackToDatabaseWhenRedisIsUnavailable() {
        CashbackRule categoryRule = CashbackRule.create("GROCERY", null, new BigDecimal("2"));
        when(redis.opsForValue()).thenThrow(new RuntimeException("redis down"));
        when(repository.findFirstByCategoryAndPromoCodeIsNullAndActiveTrue("GROCERY"))
                .thenReturn(Optional.of(categoryRule));

        Optional<CashbackRuleView> result = service.resolve("grocery", null);

        assertThat(result).isPresent();
        assertThat(result.get().percent()).isEqualByComparingTo("2");
        verify(ops, never()).get(anyString());
        verify(ops, never()).set(anyString(), anyString(), any(Duration.class));
    }

    /** Проверяет, что битый JSON в кэше игнорируется и правило загружается из БД с перезаписью кэша. */
    @Test
    void reloadsFromDatabaseWhenCachedJsonIsBroken() {
        CashbackRule categoryRule = CashbackRule.create("CLOTHING", null, new BigDecimal("10"));
        when(ops.get("cashback:rule:c:CLOTHING")).thenReturn("{broken-json");
        when(repository.findFirstByCategoryAndPromoCodeIsNullAndActiveTrue("CLOTHING"))
                .thenReturn(Optional.of(categoryRule));

        Optional<CashbackRuleView> result = service.resolve("clothing", null);

        assertThat(result).isPresent();
        assertThat(result.get().percent()).isEqualByComparingTo("10");
        verify(ops).set(eq("cashback:rule:c:CLOTHING"), anyString(), eq(TTL));
    }

    /** Проверяет, что отсутствие правила в БД кэшируется как "__NONE__". */
    @Test
    void cachesMissingRuleAsNone() {
        when(ops.get("cashback:rule:c:UNKNOWN")).thenReturn(null);
        when(repository.findFirstByCategoryAndPromoCodeIsNullAndActiveTrue("UNKNOWN"))
                .thenReturn(Optional.empty());

        Optional<CashbackRuleView> result = service.resolve("unknown", null);

        assertThat(result).isEmpty();
        verify(ops).set("cashback:rule:c:UNKNOWN", "__NONE__", TTL);
    }

    /** Проверяет, что пустая категория и отсутствие промокода возвращают empty без обращений к Redis и БД. */
    @Test
    void returnsEmptyForBlankInput() {
        assertThat(service.resolve("   ", null)).isEmpty();
        assertThat(service.resolve(null, "  ")).isEmpty();

        verifyNoInteractions(redis, repository);
    }

    /** Проверяет, что специальные символы в частях ключа кэша экранируются. */
    @Test
    void escapesSpecialCharactersInCacheKey() {
        when(ops.get("cashback:rule:pc:A%3AB:P%25Q")).thenReturn("__NONE__");
        when(ops.get("cashback:rule:p:A%3AB")).thenReturn("__NONE__");
        when(ops.get("cashback:rule:c:P%25Q")).thenReturn("__NONE__");

        assertThat(service.resolve("p%q", "a:b")).isEmpty();

        verify(ops).get("cashback:rule:pc:A%3AB:P%25Q");
    }

    /** Проверяет, что evict удаляет из Redis ключ комбинации категории и промокода. */
    @Test
    void evictDeletesComboKey() {
        service.evict("electronics", "wb15");

        verify(redis).delete("cashback:rule:pc:WB15:ELECTRONICS");
    }

    /** Проверяет, что evict по view без промокода удаляет ключ категории. */
    @Test
    void evictByViewDeletesCategoryKey() {
        service.evict(new CashbackRuleView(5L, "ELECTRONICS", null, new BigDecimal("5")));

        verify(redis).delete("cashback:rule:c:ELECTRONICS");
    }

    /** Проверяет, что ошибка удаления из Redis при evict не пробрасывается наружу. */
    @Test
    void evictSwallowsRedisErrors() {
        when(redis.delete(anyString())).thenThrow(new RuntimeException("redis down"));

        service.evict("books", null);

        verify(redis).delete("cashback:rule:c:BOOKS");
    }
}
