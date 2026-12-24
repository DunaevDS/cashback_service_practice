package ru.example.cashback_service_practice.cashback.consumer;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ru.example.cashback_service_practice.cashback.domain.PurchaseEvent;
import ru.example.cashback_service_practice.cashback.exception.InvalidPurchaseEventException;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Модульные тесты разбора и валидации событий покупок {@link PurchaseEventParser}.
 */
class PurchaseEventParserTest {

    private ObjectMapper objectMapper;
    private PurchaseEventParser parser;

    /** Конструктор по умолчанию для JUnit. */
    PurchaseEventParserTest() {
    }

    /** Готовит ObjectMapper с модулем дат и разрешением неизвестных полей, создаёт парсер. */
    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        objectMapper.findAndRegisterModules();
        objectMapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        parser = new PurchaseEventParser(objectMapper);
    }

    /** Проверяет корректный разбор, обрезку пробелов, верхний регистр category/promo и масштаб суммы. */
    @Test
    void parsesAndNormalizesValidEvent() {
        String json = """
                {
                  "purchaseId": " p-1 ",
                  "userId": " 42 ",
                  "amount": 1000.5,
                  "category": " electronics ",
                  "promoCode": " wb15 ",
                  "occurredAt": "2026-01-02T03:04:05Z",
                  "unknownField": "ignored"
                }
                """;

        PurchaseEvent event = parser.parse(json);

        assertThat(event.purchaseId()).isEqualTo("p-1");
        assertThat(event.userId()).isEqualTo("42");
        assertThat(event.amount()).isEqualTo(new BigDecimal("1000.50"));
        assertThat(event.category()).isEqualTo("ELECTRONICS");
        assertThat(event.promoCode()).isEqualTo("WB15");
        assertThat(event.occurredAt()).isEqualTo(Instant.parse("2026-01-02T03:04:05Z"));
    }

    /** Проверяет, что пустой или отсутствующий promoCode нормализуется в null. */
    @Test
    void normalizesBlankPromoCodeToNull() {
        String blankPromo = """
                {"purchaseId":"p-2","userId":"1","amount":10.00,"category":"books",
                 "promoCode":"   ","occurredAt":"2026-01-02T03:04:05Z"}
                """;
        String missingPromo = """
                {"purchaseId":"p-3","userId":"1","amount":10,"category":"books",
                 "occurredAt":"2026-01-02T03:04:05Z"}
                """;

        assertThat(parser.parse(blankPromo).promoCode()).isNull();
        PurchaseEvent event = parser.parse(missingPromo);
        assertThat(event.promoCode()).isNull();
        assertThat(event.category()).isEqualTo("BOOKS");
        assertThat(event.amount()).isEqualTo(new BigDecimal("10.00"));
    }

    /** Проверяет, что сумма с лишними незначащими нулями (10.100) приводится к масштабу 2. */
    @Test
    void normalizesTrailingZerosInAmount() {
        String json = """
                {"purchaseId":"p-4","userId":"1","amount":10.100,"category":"books",
                 "occurredAt":"2026-01-02T03:04:05Z"}
                """;

        PurchaseEvent event = parser.parse(json);

        assertThat(event.amount()).isEqualTo(new BigDecimal("10.10"));
        assertThat(event.amount().scale()).isEqualTo(2);
    }

    /** Проверяет ошибку при битом JSON. */
    @Test
    void rejectsMalformedJson() {
        assertThatThrownBy(() -> parser.parse("{not-json"))
                .isInstanceOf(InvalidPurchaseEventException.class);
    }

    /** Проверяет ошибку при JSON-значении null. */
    @Test
    void rejectsNullEvent() {
        assertThatThrownBy(() -> parser.parse("null"))
                .isInstanceOf(InvalidPurchaseEventException.class);
    }

    /** Проверяет ошибку при пустом или отсутствующем purchaseId. */
    @Test
    void rejectsBlankOrMissingPurchaseId() {
        assertThatThrownBy(() -> parser.parse("""
                {"purchaseId":"   ","userId":"1","amount":10.00,"category":"books",
                 "occurredAt":"2026-01-02T03:04:05Z"}
                """)).isInstanceOf(InvalidPurchaseEventException.class);
        assertThatThrownBy(() -> parser.parse("""
                {"userId":"1","amount":10.00,"category":"books","occurredAt":"2026-01-02T03:04:05Z"}
                """)).isInstanceOf(InvalidPurchaseEventException.class);
    }

    /** Проверяет ошибку при пустом или отсутствующем userId. */
    @Test
    void rejectsBlankOrMissingUserId() {
        assertThatThrownBy(() -> parser.parse("""
                {"purchaseId":"p-5","userId":"","amount":10.00,"category":"books",
                 "occurredAt":"2026-01-02T03:04:05Z"}
                """)).isInstanceOf(InvalidPurchaseEventException.class);
        assertThatThrownBy(() -> parser.parse("""
                {"purchaseId":"p-5","amount":10.00,"category":"books","occurredAt":"2026-01-02T03:04:05Z"}
                """)).isInstanceOf(InvalidPurchaseEventException.class);
    }

    /** Проверяет ошибку при пустой или отсутствующей category. */
    @Test
    void rejectsBlankOrMissingCategory() {
        assertThatThrownBy(() -> parser.parse("""
                {"purchaseId":"p-6","userId":"1","amount":10.00,"category":" ",
                 "occurredAt":"2026-01-02T03:04:05Z"}
                """)).isInstanceOf(InvalidPurchaseEventException.class);
        assertThatThrownBy(() -> parser.parse("""
                {"purchaseId":"p-6","userId":"1","amount":10.00,"occurredAt":"2026-01-02T03:04:05Z"}
                """)).isInstanceOf(InvalidPurchaseEventException.class);
    }

    /** Проверяет ошибку при сумме null, нулевой или отрицательной. */
    @Test
    void rejectsNonPositiveOrMissingAmount() {
        assertThatThrownBy(() -> parser.parse("""
                {"purchaseId":"p-7","userId":"1","amount":0,"category":"books",
                 "occurredAt":"2026-01-02T03:04:05Z"}
                """)).isInstanceOf(InvalidPurchaseEventException.class);
        assertThatThrownBy(() -> parser.parse("""
                {"purchaseId":"p-7","userId":"1","amount":-15.50,"category":"books",
                 "occurredAt":"2026-01-02T03:04:05Z"}
                """)).isInstanceOf(InvalidPurchaseEventException.class);
        assertThatThrownBy(() -> parser.parse("""
                {"purchaseId":"p-7","userId":"1","category":"books","occurredAt":"2026-01-02T03:04:05Z"}
                """)).isInstanceOf(InvalidPurchaseEventException.class);
    }

    /** Проверяет ошибку при сумме с более чем двумя знаками после запятой. */
    @Test
    void rejectsAmountWithMoreThanTwoDecimals() {
        assertThatThrownBy(() -> parser.parse("""
                {"purchaseId":"p-8","userId":"1","amount":10.123,"category":"books",
                 "occurredAt":"2026-01-02T03:04:05Z"}
                """)).isInstanceOf(InvalidPurchaseEventException.class);
    }

    /** Проверяет ошибку при отсутствующем occurredAt. */
    @Test
    void rejectsMissingOccurredAt() {
        assertThatThrownBy(() -> parser.parse("""
                {"purchaseId":"p-9","userId":"1","amount":10.00,"category":"books"}
                """)).isInstanceOf(InvalidPurchaseEventException.class);
    }

    /** Проверяет ошибку при превышении максимальной длины purchaseId (128 символов). */
    @Test
    void rejectsTooLongPurchaseId() {
        String tooLong = "p".repeat(129);
        String json = """
                {"purchaseId":"%s","userId":"1","amount":10.00,"category":"books",
                 "occurredAt":"2026-01-02T03:04:05Z"}
                """.formatted(tooLong);

        assertThatThrownBy(() -> parser.parse(json))
                .isInstanceOf(InvalidPurchaseEventException.class);
    }

    /** Проверяет ошибку при превышении максимальной длины category (64 символа). */
    @Test
    void rejectsTooLongCategory() {
        String tooLong = "C".repeat(65);
        String json = """
                {"purchaseId":"p-10","userId":"1","amount":10.00,"category":"%s",
                 "occurredAt":"2026-01-02T03:04:05Z"}
                """.formatted(tooLong);

        assertThatThrownBy(() -> parser.parse(json))
                .isInstanceOf(InvalidPurchaseEventException.class);
    }
}
