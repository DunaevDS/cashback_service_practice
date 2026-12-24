package ru.example.cashback_service_practice.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.web.util.UriComponentsBuilder;
import ru.example.cashback_service_practice.auth.dto.LoginRequest;
import ru.example.cashback_service_practice.auth.dto.MeResponse;
import ru.example.cashback_service_practice.auth.dto.RegisterRequest;
import ru.example.cashback_service_practice.auth.dto.TokenResponse;
import ru.example.cashback_service_practice.cashback.analytics.AccrualReport;
import ru.example.cashback_service_practice.cashback.analytics.CategoryReport;
import ru.example.cashback_service_practice.cashback.rules.RuleResponse;
import ru.example.cashback_service_practice.support.AbstractIntegrationTest;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Сквозные тесты полного потока: HTTP регистрация, Kafka purchases, PostgreSQL, outbox, Redis-кэш правил,
 * ClickHouse-отчёты, DLT и метрики Prometheus.
 */
class PurchaseFlowE2ETest extends AbstractIntegrationTest {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private ObjectMapper objectMapper;

    /** Конструктор по умолчанию для JUnit. */
    PurchaseFlowE2ETest() {
    }

    /** Проверяет начисление кешбэка, идемпотентность дубля, outbox и сообщение в balance-credits. */
    @Test
    void purchaseAwardsCashbackAndDuplicateIsIdempotent() throws Exception {
        RegisteredUser user = registerUser("e2e_acc");
        assertThat(user.balance()).isEqualByComparingTo("0.00");

        String purchaseId = "e2e-" + UUID.randomUUID();
        Instant occurredAt = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        producePurchase(purchaseId, user.userId().toString(), "1000.00", "ELECTRONICS", null, occurredAt);

        awaitBalance(user.accessToken(), "50.00");

        double duplicateBefore = metricOrDefault(fetchPrometheus(), "cashback_purchases_processed_total",
                Map.of("result", "duplicate"), 0.0);
        producePurchase(purchaseId, user.userId().toString(), "1000.00", "ELECTRONICS", null, occurredAt);
        awaitMetricAbove("cashback_purchases_processed_total", Map.of("result", "duplicate"), duplicateBefore);

        Awaitility.await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(300)).untilAsserted(() -> {
            List<Map<String, Object>> outbox = jdbc.queryForList(
                    "SELECT event_type, topic, payload::text AS payload, event_id, sent_at FROM outbox_events "
                            + "WHERE payload->>'purchaseId' = ? ORDER BY id", purchaseId);
            assertThat(outbox).hasSize(2);
            assertThat(outbox).extracting(row -> row.get("event_type"))
                    .containsExactlyInAnyOrder("BalanceCredited", "AccrualCreated");
            assertThat(outbox).allSatisfy(row -> assertThat(row.get("sent_at")).isNotNull());
        });

        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM cashback_accruals WHERE purchase_id = ?", Integer.class, purchaseId))
                .isEqualTo(1);
        Map<String, Object> accrual = jdbc.queryForMap(
                "SELECT user_id, purchase_amount, category, percent, cashback_amount, status "
                        + "FROM cashback_accruals WHERE purchase_id = ?", purchaseId);
        assertThat(accrual.get("user_id")).isEqualTo(user.userId().toString());
        assertThat((BigDecimal) accrual.get("purchase_amount")).isEqualByComparingTo("1000.00");
        assertThat((BigDecimal) accrual.get("percent")).isEqualByComparingTo("5");
        assertThat((BigDecimal) accrual.get("cashback_amount")).isEqualByComparingTo("50.00");
        assertThat(accrual.get("category")).isEqualTo("ELECTRONICS");
        assertThat(accrual.get("status")).isEqualTo("ACCRUED");

        Map<String, Object> balanceRow = jdbc.queryForMap(
                "SELECT event_id, topic, payload::text AS payload FROM outbox_events "
                        + "WHERE payload->>'purchaseId' = ? AND event_type = 'BalanceCredited'", purchaseId);
        UUID balanceEventId = (UUID) balanceRow.get("event_id");
        assertThat(balanceRow.get("topic")).isEqualTo("balance-credits");
        JsonNode balancePayload = objectMapper.readTree((String) balanceRow.get("payload"));
        assertThat(balancePayload.get("amount").decimalValue()).isEqualByComparingTo("50.00");
        assertThat(balancePayload.get("currency").asText()).isEqualTo("RUB");

        Map<String, Object> accrualRow = jdbc.queryForMap(
                "SELECT topic, payload::text AS payload FROM outbox_events "
                        + "WHERE payload->>'purchaseId' = ? AND event_type = 'AccrualCreated'", purchaseId);
        assertThat(accrualRow.get("topic")).isEqualTo("cashback-analytics");
        JsonNode accrualPayload = objectMapper.readTree((String) accrualRow.get("payload"));
        assertThat(accrualPayload.get("cashbackAmount").decimalValue()).isEqualByComparingTo("50.00");
        assertThat(accrualPayload.get("percent").decimalValue()).isEqualByComparingTo("5");

        List<String> balanceMessages = awaitTopicMessages("balance-credits",
                value -> purchaseId.equals(purchaseIdOf(value)), 1, Duration.ofSeconds(2), Duration.ofSeconds(40));
        assertThat(balanceMessages).hasSize(1);
        JsonNode balanceEvent = objectMapper.readTree(balanceMessages.get(0));
        assertThat(balanceEvent.get("purchaseId").asText()).isEqualTo(purchaseId);
        assertThat(balanceEvent.get("amount").decimalValue()).isEqualByComparingTo("50.00");
        assertThat(balanceEvent.get("eventId").asText()).isEqualTo(balanceEventId.toString());
        assertThat(balanceEvent.get("userId").asText()).isEqualTo(user.userId().toString());

        assertThat(fetchMe(user.accessToken()).balance()).isEqualByComparingTo("50.00");
    }

    /** Проверяет отчёт из ClickHouse: владелец видит своё начисление, другой пользователь — пустой отчёт. */
    @Test
    void reportShowsAccrualsOnlyForOwner() {
        RegisteredUser owner = registerUser("e2e_rep");
        String purchaseId = "e2e-" + UUID.randomUUID();
        Instant occurredAt = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        producePurchase(purchaseId, owner.userId().toString(), "1000.00", "ELECTRONICS", null, occurredAt);
        awaitBalance(owner.accessToken(), "50.00");

        Instant from = occurredAt.minus(Duration.ofHours(1));
        Instant to = Instant.now().plus(Duration.ofHours(1));

        Awaitility.await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(300)).untilAsserted(() -> {
            AccrualReport report = fetchReport(owner.accessToken(), from, to);
            assertThat(report.totalCashback()).isEqualByComparingTo("50.00");
            assertThat(report.purchaseCount()).isEqualTo(1L);
            assertThat(report.byCategory()).hasSize(1);
            CategoryReport category = report.byCategory().get(0);
            assertThat(category.category()).isEqualTo("ELECTRONICS");
            assertThat(category.purchaseCount()).isEqualTo(1L);
            assertThat(category.cashbackTotal()).isEqualByComparingTo("50.00");
        });

        RegisteredUser stranger = registerUser("e2e_other");
        AccrualReport strangerReport = fetchReport(stranger.accessToken(), from, to);
        assertThat(strangerReport.totalCashback()).isEqualByComparingTo("0.00");
        assertThat(strangerReport.purchaseCount()).isZero();
        assertThat(strangerReport.byCategory()).isEmpty();
        assertThat(strangerReport.userId()).isEqualTo(stranger.userId().toString());

        ResponseEntity<String> unauthorized = rest.getForEntity(reportUrl(from, to), String.class);
        assertThat(unauthorized.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        ResponseEntity<String> invalidPeriod = rest.exchange(reportUrl(to, from), HttpMethod.GET,
                new HttpEntity<>(bearerHeaders(owner.accessToken())), String.class);
        assertThat(invalidPeriod.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    /** Проверяет админский цикл правил: создание, начисление по новому правилу, деактивация и NO_RULE с негативным кэшем. */
    @Test
    void adminRuleLifecycleChangesProcessingOutcome() {
        ResponseEntity<TokenResponse> adminLogin = rest.postForEntity("/login",
                new LoginRequest("admin", "admin12345"), TokenResponse.class);
        assertThat(adminLogin.getStatusCode()).isEqualTo(HttpStatus.OK);
        String adminToken = adminLogin.getBody().accessToken();

        String category = "E2E_CAT";
        Map<String, Object> rulePayload = new LinkedHashMap<>();
        rulePayload.put("category", category);
        rulePayload.put("promoCode", null);
        rulePayload.put("percent", new BigDecimal("12.5"));
        ResponseEntity<RuleResponse> createdResponse = rest.exchange("/api/admin/rules", HttpMethod.POST,
                new HttpEntity<>(rulePayload, bearerHeaders(adminToken)), RuleResponse.class);
        assertThat(createdResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        RuleResponse created = createdResponse.getBody();
        assertThat(created).isNotNull();
        assertThat(created.id()).isNotNull();
        assertThat(created.category()).isEqualTo(category);
        assertThat(created.percent()).isEqualByComparingTo("12.5");
        assertThat(created.active()).isTrue();

        RegisteredUser user = registerUser("e2e_rule");
        String firstPurchase = "e2e-" + UUID.randomUUID();
        producePurchase(firstPurchase, user.userId().toString(), "200.00", category, null, Instant.now());
        awaitBalance(user.accessToken(), "25.00");

        ResponseEntity<RuleResponse> deletedResponse = rest.exchange("/api/admin/rules/" + created.id(),
                HttpMethod.DELETE, new HttpEntity<>(bearerHeaders(adminToken)), RuleResponse.class);
        assertThat(deletedResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(deletedResponse.getBody()).isNotNull();
        assertThat(deletedResponse.getBody().active()).isFalse();
        assertThat(jdbc.queryForObject("SELECT active FROM cashback_rules WHERE id = ?", Boolean.class, created.id()))
                .isFalse();

        String secondPurchase = "e2e-" + UUID.randomUUID();
        producePurchase(secondPurchase, user.userId().toString(), "200.00", category, null, Instant.now());

        Awaitility.await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(300)).untilAsserted(() ->
                assertThat(jdbc.queryForObject(
                        "SELECT status FROM cashback_accruals WHERE purchase_id = ?", String.class, secondPurchase))
                        .isEqualTo("NO_RULE"));

        assertThat(jdbc.queryForObject(
                "SELECT cashback_amount FROM cashback_accruals WHERE purchase_id = ?", BigDecimal.class, secondPurchase))
                .isEqualByComparingTo("0.00");
        assertThat(fetchMe(user.accessToken()).balance()).isEqualByComparingTo("25.00");
        assertThat(redis.opsForValue().get("cashback:rule:c:" + category)).isEqualTo("__NONE__");
    }

    /** Проверяет, что битое событие уходит в purchases.DLT, а консьюмер продолжает обрабатывать валидные покупки. */
    @Test
    void invalidEventGoesToDltAndConsumerRecovers() throws Exception {
        String invalidPayload = "{not-json";
        kafkaTemplate.send("purchases", "bad-" + UUID.randomUUID(), invalidPayload)
                .get(10, TimeUnit.SECONDS);

        List<String> dltValues = awaitTopicMessages("purchases.DLT", invalidPayload::equals, 1,
                Duration.ofSeconds(2), Duration.ofSeconds(40));
        assertThat(dltValues).hasSize(1);

        RegisteredUser user = registerUser("e2e_dlt");
        String purchaseId = "e2e-" + UUID.randomUUID();
        producePurchase(purchaseId, user.userId().toString(), "100.00", "BOOKS", null, Instant.now());

        awaitBalance(user.accessToken(), "7.00");
    }

    /** Проверяет, что /actuator/prometheus отдаёт счётчики, таймеры, gauge error ratio, outbox и Kafka lag. */
    @Test
    void prometheusExposesProcessingAndKafkaMetrics() throws Exception {
        String before = fetchPrometheus();
        double accruedBefore = metricOrDefault(before, "cashback_purchases_processed_total",
                Map.of("result", "accrued"), 0.0);
        double duplicateBefore = metricOrDefault(before, "cashback_purchases_processed_total",
                Map.of("result", "duplicate"), 0.0);
        double failedBefore = metricOrDefault(before, "cashback_purchases_failed_total",
                Map.of("reason", "invalid_event"), 0.0);

        RegisteredUser user = registerUser("e2e_met");
        String purchaseId = "e2e-" + UUID.randomUUID();
        producePurchase(purchaseId, user.userId().toString(), "100.00", "GROCERY", null, Instant.now());
        awaitBalance(user.accessToken(), "2.00");

        producePurchase(purchaseId, user.userId().toString(), "100.00", "GROCERY", null, Instant.now());
        kafkaTemplate.send("purchases", "bad-" + purchaseId, "{bad-json").get(10, TimeUnit.SECONDS);

        Awaitility.await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(500)).untilAsserted(() -> {
            String prometheus = fetchPrometheus();
            assertThat(metric(prometheus, "cashback_purchases_processed_total", Map.of("result", "accrued")))
                    .isGreaterThan(accruedBefore);
            assertThat(metric(prometheus, "cashback_purchases_processed_total", Map.of("result", "duplicate")))
                    .isGreaterThan(duplicateBefore);
            assertThat(metric(prometheus, "cashback_purchases_failed_total", Map.of("reason", "invalid_event")))
                    .isGreaterThan(failedBefore);
            assertThat(prometheus).contains("cashback_purchase_processing_seconds_bucket");
            assertThat(prometheus).contains("cashback_outbox_published_total");
            assertThat(prometheus).contains("cashback_kafka_consumer_lag");
            double errorRatio = metric(prometheus, "cashback_processing_error_ratio", Map.of());
            assertThat(errorRatio).isBetween(0.0, 1.0);
        });
    }

    /** Регистрирует нового пользователя через HTTP и возвращает его токены и профиль. */
    private RegisteredUser registerUser(String prefix) {
        String username = prefix + "_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        ResponseEntity<TokenResponse> registered = rest.postForEntity("/register",
                new RegisterRequest(username, "password123"), TokenResponse.class);
        assertThat(registered.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        TokenResponse tokens = registered.getBody();
        assertThat(tokens).isNotNull();
        MeResponse me = fetchMe(tokens.accessToken());
        return new RegisteredUser(tokens.accessToken(), tokens.refreshToken(), me.id(), me.balance());
    }

    /** Запрашивает профиль /me с Bearer-токеном. */
    private MeResponse fetchMe(String accessToken) {
        ResponseEntity<MeResponse> response = rest.exchange("/me", HttpMethod.GET,
                new HttpEntity<>(bearerHeaders(accessToken)), MeResponse.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        return response.getBody();
    }

    /** Отправляет событие покупки в Kafka и дожидается подтверждения отправки. */
    private void producePurchase(String purchaseId, String userId, String amount, String category, String promoCode,
                                 Instant occurredAt) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("purchaseId", purchaseId);
        payload.put("userId", userId);
        payload.put("amount", new BigDecimal(amount));
        payload.put("category", category);
        payload.put("promoCode", promoCode);
        payload.put("occurredAt", occurredAt);
        try {
            String json = objectMapper.writeValueAsString(payload);
            kafkaTemplate.send("purchases", purchaseId, json).get(10, TimeUnit.SECONDS);
        } catch (Exception exception) {
            throw new IllegalStateException("Не удалось отправить событие покупки " + purchaseId, exception);
        }
    }

    /** Ждёт, пока баланс пользователя в /me достигнет ожидаемого значения. */
    private void awaitBalance(String accessToken, String expected) {
        Awaitility.await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(300)).untilAsserted(() ->
                assertThat(fetchMe(accessToken).balance()).isEqualByComparingTo(expected));
    }

    /** Запрашивает отчёт /api/reports/accruals за период с Bearer-токеном. */
    private AccrualReport fetchReport(String accessToken, Instant from, Instant to) {
        ResponseEntity<AccrualReport> response = rest.exchange(reportUrl(from, to), HttpMethod.GET,
                new HttpEntity<>(bearerHeaders(accessToken)), AccrualReport.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        return response.getBody();
    }

    /** Строит URL отчёта с ISO-параметрами from/to. */
    private String reportUrl(Instant from, Instant to) {
        return UriComponentsBuilder.fromPath("/api/reports/accruals")
                .queryParam("from", from.toString())
                .queryParam("to", to.toString())
                .build().encode().toUriString();
    }

    /** Формирует HTTP-заголовки с Bearer-токеном и JSON-типом содержимого. */
    private HttpHeaders bearerHeaders(String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(accessToken);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }

    /** Запрашивает текст Prometheus-эндпоинта и проверяет статус 200. */
    private String fetchPrometheus() {
        ResponseEntity<String> response = rest.getForEntity("/actuator/prometheus", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        return response.getBody();
    }

    /** Извлекает purchaseId из JSON-значения Kafka-сообщения или возвращает null при ошибке разбора. */
    private String purchaseIdOf(String value) {
        try {
            return objectMapper.readTree(value).path("purchaseId").asText(null);
        } catch (Exception exception) {
            return null;
        }
    }

    /** Читает сообщения топика сырым консьюмером, пока не наберётся нужное количество совпадений, с grace-периодом. */
    private List<String> awaitTopicMessages(String topic, Predicate<String> valueMatches, int expectedAtLeast,
                                            Duration graceAfterFound, Duration timeout) {
        Properties properties = new Properties();
        properties.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        properties.put(ConsumerConfig.GROUP_ID_CONFIG, "raw-" + UUID.randomUUID());
        properties.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        properties.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        properties.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        properties.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        List<String> matched = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(properties)) {
            consumer.subscribe(List.of(topic));
            long deadline = System.nanoTime() + timeout.toNanos();
            long graceDeadline = 0L;
            while (System.nanoTime() < deadline) {
                ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(300));
                for (ConsumerRecord<String, String> record : records) {
                    if (record.value() != null && valueMatches.test(record.value())) {
                        matched.add(record.value());
                    }
                }
                long now = System.nanoTime();
                if (graceDeadline == 0L && matched.size() >= expectedAtLeast) {
                    graceDeadline = now + graceAfterFound.toNanos();
                }
                if (graceDeadline != 0L && now >= graceDeadline) {
                    break;
                }
            }
        }
        assertThat(matched)
                .as("Количество подходящих сообщений в топике %s", topic)
                .hasSizeGreaterThanOrEqualTo(expectedAtLeast);
        return matched;
    }

    /** Ждёт, пока значение метрики с тегами станет больше базового значения. */
    private void awaitMetricAbove(String name, Map<String, String> tags, double baseline) {
        Awaitility.await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(500)).untilAsserted(() ->
                assertThat(metricOrDefault(fetchPrometheus(), name, tags, 0.0))
                        .as("Метрика %s %s", name, tags)
                        .isGreaterThan(baseline));
    }

    /** Ищет значение метрики по имени и тегам, возвращая значение по умолчанию при отсутствии строки. */
    private double metricOrDefault(String body, String name, Map<String, String> tags, double defaultValue) {
        try {
            return metric(body, name, tags);
        } catch (AssertionError notFound) {
            return defaultValue;
        }
    }

    /** Парсит значение метрики Prometheus по точному имени и набору тегов. */
    private double metric(String body, String name, Map<String, String> tags) {
        for (String line : body.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            int space = trimmed.indexOf(' ');
            if (space <= 0) {
                continue;
            }
            int brace = trimmed.indexOf('{');
            String metricName = brace > 0 && brace < space ? trimmed.substring(0, brace) : trimmed.substring(0, space);
            if (!metricName.equals(name)) {
                continue;
            }
            String labels = brace > 0 && brace < space ? trimmed.substring(brace, space) : "";
            boolean tagsMatch = tags.entrySet().stream()
                    .allMatch(entry -> labels.contains(entry.getKey() + "=\"" + entry.getValue() + "\""));
            if (tagsMatch) {
                String valuePart = trimmed.substring(space + 1).trim();
                return Double.parseDouble(valuePart.split("\\s+")[0]);
            }
        }
        throw new AssertionError("Метрика не найдена: " + name + " " + tags);
    }

    /** Профиль зарегистрированного пользователя: токены, идентификатор и баланс. */
    private record RegisteredUser(String accessToken, String refreshToken, Long userId, BigDecimal balance) {
    }
}
