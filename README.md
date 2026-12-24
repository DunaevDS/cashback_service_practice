# Cashback Service (экосистема WB)

Учебный MVP сервис кешбэка: принимает события о покупках из Kafka, идемпотентно
начисляет кешбэк по правилам категории/промокода, атомарно пополняет баланс и пишет outbox,
строит аналитику начислений в ClickHouse и отдаёт отчёты за период. Аутентификация — JWT access +
refresh в Redis, аудит — через `REQUIRES_NEW`. Сервис полностью наблюдаем: метрики Prometheus,
структурные JSON-логи, распределённая трассировка OTLP → Jaeger.

---

## 1. Проблема

- События о покупках приходят из Kafka и могут доставляться повторно (at-least-once).
  Повторное начисление кешбэка недопустимо — нужна идемпотентность по `purchase_id`.
- Правила начисления (процент по категории и/или промокоду) читаются на каждое событие, поэтому
  должны быть «горячими» (Redis) и обновляться без рестарта.
- Пополнение баланса и публикация события во внешние системы должны быть согласованы: нельзя
  списать/начислить деньги и потерять событие (или наоборот).
- Аналитика по периодам не должна нагружать транзакционную БД.
- Нужно видеть лаг consumer-группы, долю ошибок и latency обработки, а также трассировать путь
  покупки.

## 2. Архитектура

```mermaid
flowchart LR
    P["Producer / WB"] -->|"JSON PurchaseEvent"| K1[("Kafka: purchases")]
    K1 --> C["PurchaseConsumer<br/>cashback-service"]
    C --> RS["RuleService"]
    RS <-->|"hot rules TTL 10m"| R[("Redis")]
    RS -.->|"fallback / miss"| PG[("PostgreSQL")]
    C --> TX["AccrualTransactionalService<br/>@Transactional"]
    TX -->|"INSERT ON CONFLICT"| A[("cashback_accruals<br/>UNIQUE purchase_id")]
    TX -->|"balance += cashback"| W[("wallets")]
    TX -->|"outbox rows"| O[("outbox_events")]
    O --> REL["OutboxRelay<br/>FOR UPDATE SKIP LOCKED"]
    REL -->|"BalanceCredited"| K2[("Kafka: balance-credits")]
    REL -->|"AccrualCreated"| K3[("Kafka: cashback-analytics")]
    K3 --> AC["AnalyticsConsumer"]
    AC --> CH[("ClickHouse: cashback.accruals<br/>ReplacingMergeTree")]
    API["ReportController"] --> CH
    AUTH["AuthController<br/>/register /login /me /refresh /logout"] --> PG
    AUTH --> R
    AUTH --> AUD[("audit_log")]
    APP["cashback-service"] -->|"/actuator/prometheus"| PROM["Prometheus"]
    APP -->|"OTLP HTTP"| J["Jaeger"]
    PROM --> G["Grafana"]
    J --> G
    K1 -.->|"ошибки после ретраев / невалидный JSON"| DLT[("Kafka: purchases.DLT")]
```

### Поток обработки покупки

1. `PurchaseConsumer` читает `purchases`, парсит и валидирует `PurchaseEvent`.
2. `RuleService` ищет правило в Redis (приоритет: `промокод + категория` → `промокод` → `категория`;
   при промахе или недоступности Redis — PostgreSQL, затем кэширует, негативный результат тоже).
3. `AccrualTransactionalService` в одной транзакции:
   - `INSERT ... ON CONFLICT (purchase_id) DO NOTHING` в `cashback_accruals`; если дубль — выходим
     без изменения баланса и outbox;
   - если правило не найдено — статус `NO_RULE`, баланс/outbox не меняются;
   - иначе `wallets.balance += cashback` и две строки в `outbox_events`:
     `BalanceCredited` (топик `balance-credits`) и `AccrualCreated` (топик `cashback-analytics`).
4. `OutboxRelay` раз в 500 мс забирает пачку готовых событий `FOR UPDATE SKIP LOCKED`,
   публикует в Kafka синхронно и проставляет `sent_at`. Успешные строки фиксируются, а неудачная
   откладывается с backoff (`attempts`, `next_attempt_at`) и повторяется позже (at-least-once).
5. `AnalyticsConsumer` пишет `AccrualCreated` в ClickHouse (`ReplacingMergeTree` по `purchase_id`
   защищает от дублей при повторной доставке).
6. Отчёт: `GET /api/reports/accruals?from=...&to=...` — агрегаты по категориям из ClickHouse.

### Стек

Java 21, Spring Boot 3.5.16, Spring Security (JWT HS256 + BCrypt), Spring Kafka, Spring Data JPA /
Hibernate + JdbcTemplate, PostgreSQL 16 + Flyway, Redis 7.4, Apache Kafka 3.9 (KRaft), ClickHouse 24.8
(JDBC), Micrometer + Prometheus + Grafana, OpenTelemetry + Jaeger, logstash-logback-encoder.

---

## 3. Быстрый старт

Требования: Docker + Docker Compose v2. Для локальной сборки/тестов — JDK 21 и Maven (или `mvnw`).

```bash
docker compose up --build -d
docker compose ps
```

Поднимаются: `postgres`, `redis`, `kafka`, `clickhouse`, `jaeger`, `app`, `prometheus`, `grafana`.
Все порты привязаны к `127.0.0.1` (локальный запуск). Если порт занят, его можно переопределить,
например: `POSTGRES_PORT=15432 APP_PORT=18080 docker compose up --build -d` (в PowerShell —
через `$env:POSTGRES_PORT="15432"; $env:APP_PORT="18080"`). Остальные override-переменные:
`REDIS_PORT`, `KAFKA_PORT`, `CLICKHOUSE_HTTP_PORT`, `CLICKHOUSE_NATIVE_PORT`, `JAEGER_UI_PORT`,
`JAEGER_OTLP_HTTP_PORT`, `PROMETHEUS_PORT`, `GRAFANA_PORT`.

> **Безопасность локального стенда.** Значения `JWT_SECRET`, `CASHBACK_ADMIN_PASSWORD` и пароли
> БД/отсутствие аутентификации Redis/Kafka/ClickHouse в compose предназначены только для
> локальной разработки. Для любого общего окружения задайте свои секреты, смените пароль
> администратора и закройте инфраструктурные порты.

| Сервис | URL | Доступ |
|---|---|---|
| REST API | http://localhost:8080 | — |
| Swagger/OpenAPI | не подключён (см. примеры curl ниже) | — |
| Health | http://localhost:8080/actuator/health | — |
| Prometheus metrics | http://localhost:8080/actuator/prometheus | — |
| Prometheus UI | http://localhost:9090 | — |
| Grafana | http://localhost:3000 | `admin` / `admin` |
| Jaeger UI | http://localhost:16686 | — |
| ClickHouse HTTP | http://localhost:8123 | `default` без пароля |

Администратор создаётся при старте из `CASHBACK_ADMIN_USERNAME` / `CASHBACK_ADMIN_PASSWORD`
(по умолчанию в compose `admin` / `admin12345` — **смените в реальном окружении**).
Остальные настройки — переменные окружения из `application.yml` (см. раздел «Конфигурация»).

Остановить: `docker compose down` (с данными: `docker compose down -v`).

---

## 4. API

Аутентификация stateless: защищённые эндпоинты требуют `Authorization: Bearer <accessToken>`.
Для удобства пути аутентификации доступны как в корне (`/register`), так и с префиксом
`/api/auth/register`.

### 4.1 Аутентификация

```bash
# Регистрация (201, сразу возвращает пару токенов)
curl -s -X POST http://localhost:8080/register \
  -H "Content-Type: application/json" \
  -d '{"username":"alice","password":"password123"}'

# Логин (200)
curl -s -X POST http://localhost:8080/login \
  -H "Content-Type: application/json" \
  -d '{"username":"alice","password":"password123"}'

# Текущий пользователь и баланс
curl -s http://localhost:8080/me -H "Authorization: Bearer $ACCESS"

# Обновление пары токенов (refresh ротируется: старый становится недействительным)
curl -s -X POST http://localhost:8080/refresh \
  -H "Content-Type: application/json" \
  -d "{\"refreshToken\":\"$REFRESH\"}"

# Выход: refresh-токен удаляется из Redis (204)
curl -s -o /dev/null -w "%{http_code}\n" -X POST http://localhost:8080/logout \
  -H "Authorization: Bearer $ACCESS" \
  -H "Content-Type: application/json" \
  -d "{\"refreshToken\":\"$REFRESH\"}"
```

Ответ токенов: `{"accessToken":"...","refreshToken":"...","tokenType":"Bearer","expiresInSeconds":900}`.
Access живёт 15 минут, refresh — 7 дней. Пароли хранятся только как BCrypt-хэш.

### 4.2 Правила начисления (роль `ADMIN`)

```bash
# Логин админа
ADMIN_TOKEN=$(curl -s -X POST http://localhost:8080/login -H "Content-Type: application/json" \
  -d '{"username":"admin","password":"admin12345"}' | jq -r .accessToken)

# Создать/обновить правило (promo + category, promo или category)
curl -s -X POST http://localhost:8080/api/admin/rules \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
  -d '{"category":"ELECTRONICS","promoCode":"ELECTRO20","percent":20}'

# Список правил
curl -s http://localhost:8080/api/admin/rules -H "Authorization: Bearer $ADMIN_TOKEN"

# Деактивировать правило (кэш Redis инвалидируется)
curl -s -X DELETE http://localhost:8080/api/admin/rules/1 -H "Authorization: Bearer $ADMIN_TOKEN"
```

Стартовые правила (Flyway `V2`): `ELECTRONICS` 5%, `CLOTHING` 10%, `GROCERY` 2%, `BOOKS` 7%,
промокод `WB15` 15%, комбинация `ELECTRONICS` + `ELECTRO20` 20%. Названия категорий и промокодов
нормализуются в верхний регистр. Приоритет: комбинация → промокод → категория.

### 4.3 Отправка события покупки в Kafka

```bash
docker compose exec -T kafka /opt/kafka/bin/kafka-console-producer.sh \
  --bootstrap-server kafka:29092 --topic purchases <<'EOF'
{"purchaseId":"p-1001","userId":"1","amount":1000.00,"category":"ELECTRONICS","promoCode":null,"occurredAt":"2026-12-24T10:00:00Z"}
EOF
```

`userId` для локально зарегистрированного пользователя равен его `id` из `/me` (id передаётся
строкой). Для внешних пользователей WB это может быть любой строковый идентификатор.

Повторная отправка того же `purchaseId` не изменит баланс (дубль), но событие будет
обработано и залогировано.

### 4.4 Отчёт по начислениям за период

```bash
curl -s "http://localhost:8080/api/reports/accruals?from=2026-12-01T00:00:00Z&to=2027-01-01T00:00:00Z" \
  -H "Authorization: Bearer $ACCESS"
```

Пример ответа:

```json
{
  "from": "2026-12-01T00:00:00Z",
  "to": "2027-01-01T00:00:00Z",
  "userId": "1",
  "totalCashback": 50.00,
  "purchaseCount": 1,
  "byCategory": [
    {"category": "ELECTRONICS", "purchaseCount": 1, "cashbackTotal": 50.00}
  ]
}
```

Обычный пользователь видит только свои начисления (`userId` = его id), `ADMIN` — все (`userId: null`).
Границы периода: `from` включительно, `to` исключительно. Если `from >= to` или параметр не
ISO-8601 — 400. Данные в ClickHouse появляются с задержкой (outbox → Kafka → consumer), обычно
меньше секунды.

### 4.5 Ошибки

Единый JSON-формат: `{"timestamp":"...","status":400,"error":"Bad Request","message":"...","path":"/..."}`.
- 400 — невалидный запрос/период;
- 401 — нет/невалидный access-токен, неверный логин, невалидный refresh;
- 403 — недостаточно прав (например, не-ADMIN на `/api/admin/**`);
- 404 — правило не найдено;
- 409 — username уже занят.

---

## 5. Надёжность и идемпотентность

- **UNIQUE(purchase_id)** в `cashback_accruals` + `INSERT ... ON CONFLICT DO NOTHING` — двойное
  начисление невозможно даже при параллельной обработке дублей.
- **Одна транзакция**: вставка начисления, `wallets.balance += cashback`, две строки outbox.
- **Outbox relay** — at-least-once; потребители должны дедуплицировать по `eventId`/`purchaseId`.
- **Kafka consumer**: `ack-mode: record`, `auto.offset.reset: earliest`. Невалидные события и
  события, не обработанные после 3 ретраев (500 мс), уходят в `purchases.DLT`; аналитические —
  в `cashback-analytics.DLT`.
- **ClickHouse**: `ReplacingMergeTree(ingested_at) ORDER BY purchase_id`, чтение с `FINAL`.
- **Redis недоступен**: правила читаются из PostgreSQL (fallback); register/login/refresh/logout
  требуют Redis (refresh-токен хранится там).
- **Проблемная outbox-строка не блокирует остальные**: `OutboxRelay` фиксирует успешные строки
  пачки, а неудачную откладывает (`attempts`, `next_attempt_at`, backoff до 12 секунд) и повторяет
  позже. Автоматического карантина/DLT для outbox нет — постоянные ошибки видны в логах.
- **Схема ClickHouse** создаётся при старте и перепроверяется каждые 5 секунд, пока не будет
  успешно создана (если ClickHouse поднялся позже приложения).

## 6. Наблюдаемость

### Метрики (`/actuator/prometheus`, job `cashback-service` в Prometheus)

| Метрика | Смысл |
|---|---|
| `cashback_kafka_consumer_lag{topic,partition,group}` | лаг consumer-группы по партициям (Gauge) |
| `cashback_purchases_processed_total{result}` | исходы: `accrued`, `duplicate`, `no_rule` |
| `cashback_purchases_failed_total{reason}` | ошибки обработки |
| `cashback_processing_error_ratio` | доля ошибок `failed / (processed + failed)`, 0..1 |
| `cashback_purchase_processing_seconds_bucket/...` | latency обработки покупки (гистограмма) |
| `cashback_outbox_published_total{topic}` | опубликованные outbox-события |

Полезные PromQL-запросы:

```promql
# Суммарный лаг consumer-группы
sum(cashback_kafka_consumer_lag)

# Доля ошибок (in-process gauge)
cashback_processing_error_ratio

# Доля ошибок за 5 минут по счётчикам (устойчивее к рестартам)
sum(rate(cashback_purchases_failed_total[5m]))
/
clamp_min(
  sum(rate(cashback_purchases_processed_total[5m])) + sum(rate(cashback_purchases_failed_total[5m])),
  1e-9
)

# p95 latency обработки
histogram_quantile(0.95, sum by (le) (rate(cashback_purchase_processing_seconds_bucket[5m])))

# Скорость обработки по исходам
sum by (result) (rate(cashback_purchases_processed_total[5m]))
```

### Логи

JSON в stdout (`docker compose logs -f app`), поля: `@timestamp`, `service`, `level`, `message`,
`traceId`, `spanId`, `purchaseId`, `userId` (MDC), структурированные поля обработки
(`topic`, `partition`, `offset`, `outcome`, `latencyMs`). Токены и пароли не логируются.

### Трассировка

OTLP HTTP → Jaeger (`http://localhost:4318/v1/traces`, UI http://localhost:16686). Включены
observation для Kafka listener/producer и HTTP; `traceparent` сохраняется в outbox и передаётся
заголовком Kafka, поэтому аналитический consumer связан с исходной обработкой покупки. Семплирование
по умолчанию 1.0 (`TRACING_SAMPLING_PROBABILITY`).

## 7. Тесты

```bash
# Windows PowerShell: JDK 21
$env:JAVA_HOME="$env:USERPROFILE\.jdks\jdk21.0.6_7"
./mvnw test
```

- **Unit-тесты** — калькулятор кешбэка, парсер/валидация события, JWT, кэш правил, расчёт лага,
  агрегация отчёта (Mockito, без Docker).
- **Интеграционные тесты (Testcontainers)** — PostgreSQL, Redis, Kafka, ClickHouse: регистрация/
  логин/refresh/logout/аудит (`REQUIRES_NEW`), идемпотентность начисления и outbox, DLT.
- **E2E** — полный путь: регистрация → событие в Kafka → начисление → `/me` (баланс) →
  `balance-credits` в Kafka → ClickHouse → отчёт по периоду; дубль не меняет баланс; метрики
  присутствуют в `/actuator/prometheus`.

Для тестов нужен запущенный Docker (Testcontainers сам поднимает контейнеры).

Фактический прогон `mvn clean test` (JDK 21): **73 теста — 0 failures, 0 errors, 0 skipped**
(58 unit + 10 интеграционных + 5 e2e). Стек `docker compose up --build -d` проверен вживую:
health UP, регистрация → покупка в Kafka → баланс 50.00 → отчёт ClickHouse 50.00 → метрики в
Prometheus, сервис `cashback-service` виден в Jaeger, Grafana отвечает.

## 8. Компромиссы и ограничения

- **At-least-once, не exactly-once**: outbox-релей может опубликовать событие повторно при сбое
  между отправкой и коммитом; идемпотентность обеспечивается на потребителях.
- **Outbox-релей отправляет внутри транзакции БД** и держит блокировки строк пачки; для высоких
  нагрузок стоит вынести claim/publish/mark в отдельные шаги. Неудачные строки повторяются
  бесконечно с backoff, без карантина и алерта — постоянный сбой требует разбора по логам.
- **Гонка обновления правила и заполнения кэша**: consumer, прочитавший старое правило из БД до
  коммита администратора, теоретически может записать его в Redis уже после инвалидации. Это
  ограничено TTL кэша (10 минут); при строгой необходимости используется версионирование ключей.
- **Административный upsert правила** читает таблицу правил (она маленькая) и при конкурентном
  создании одной цели проигравший запрос получит 500 из-за UNIQUE-индекса; дубль в БД не появится.
- **Точность времени**: ClickHouse хранит `DateTime64(3)` (миллисекунды), поэтому границы отчёта
  и `occurredAt` с большей точностью усекаются до миллисекунд; контракт — UTC.
- **Kafka lag** при отсутствии закоммиченного offset считается от нуля, а не от `logStartOffset`
  (для новой группы с непустым логом значение может быть завышено). При ошибке опроса остаётся
  последнее успешное значение.
- **Публичный Actuator** (`health`, `prometheus`) доступен без аутентификации на порту API — для
  учебного стенда; в проде scrape и подробный health выносят во внутренний контур.
- **Нет rate limiting** на `/login` и `/register` на уровне приложения (BCrypt и аудит — дорогие
  операции); ограничение предполагается на API Gateway/ingress.
- **Outbox передаёт `traceparent` упрощённо** с флагом `-01`; при семплировании < 1.0 возможны
  лишние downstream-спаны без экспортированного родителя.
- **Access-токен не отзывается при logout** — живёт до 15 минут; refresh отзывается сразу.
- **Ротация refresh-токена** означает, что параллельные refresh-запросы одного клиента
  конкурируют: успешен только один, остальные получают 401.
- **Redis — SPOF для register/login/refresh/logout**; для правил есть fallback в PostgreSQL.
- **ClickHouse `FINAL`** даёт точную дедупликацию, но дороже обычного чтения; большие объёмы
  требуют материализованных представлений/партиционирования по дате.
- **Gauge лага** опрашивает Kafka Admin API каждые 5 секунд; при большом кластере лучше Kafka
  Exporter/Burrow. In-memory `error_ratio` сбрасывается при рестарте — для алертов используйте
  `rate(...)`.
- **DLT без автоматического replay** — сообщения разбираются вручную.
- **Полного CRUD пользователей/ролей нет**: роль задаётся при регистрации (`USER`) или
  bootstrap-админом; управление правилами доступно только `ADMIN`.
- **Схема ClickHouse создаётся приложением**, а не отдельным мигратором (нет Flyway-модуля).
- **Версия Spring Boot 3.5.16** выбрана вместо 4.x ради стабильности экосистемы (Spring Kafka,
  Testcontainers, JJWT) на момент выполнения; код на Java 21.

## 9. Конфигурация (основные переменные)

| Переменная | По умолчанию | Назначение |
|---|---|---|
| `SPRING_DATASOURCE_URL/USERNAME/PASSWORD` | `jdbc:postgresql://localhost:5432/cashback` / `cashback` / `cashback` | PostgreSQL |
| `REDIS_HOST`, `REDIS_PORT` | `localhost`, `6379` | Redis |
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | Kafka |
| `CLICKHOUSE_URL`, `CLICKHOUSE_USERNAME`, `CLICKHOUSE_PASSWORD` | `jdbc:ch://localhost:8123/default`, `default`, `` | ClickHouse JDBC |
| `JWT_SECRET` | dev-секрет (заменить!) | подпись HS256, ≥32 байт |
| `ACCESS_TOKEN_TTL`, `REFRESH_TOKEN_TTL` | `15m`, `7d` | TTL токенов |
| `RULES_CACHE_TTL` | `10m` | TTL кэша правил в Redis |
| `PURCHASES_TOPIC`, `BALANCE_CREDITS_TOPIC`, `ANALYTICS_TOPIC` | `purchases`, `balance-credits`, `cashback-analytics` | топики |
| `CONSUMER_GROUP`, `ANALYTICS_GROUP` | `cashback-service`, `cashback-analytics-writer` | группы |
| `OUTBOX_POLL_INTERVAL`, `OUTBOX_BATCH_SIZE`, `OUTBOX_SEND_TIMEOUT` | `500ms`, `100`, `5s` | outbox relay |
| `CLICKHOUSE_POOL_SIZE`, `CLICKHOUSE_SCHEMA_RETRY_INTERVAL` | `5`, `5000ms` | пул ClickHouse и повтор инициализации схемы |
| `KAFKA_LAG_METRICS_ENABLED`, `KAFKA_LAG_REFRESH_INTERVAL` | `true`, `5000ms` | метрика лага |
| `MANAGEMENT_OTLP_TRACING_ENDPOINT` | `http://localhost:4318/v1/traces` | OTLP |
| `TRACING_SAMPLING_PROBABILITY` | `1.0` | семплирование |
| `CASHBACK_ADMIN_USERNAME`, `CASHBACK_ADMIN_PASSWORD` | пусто | bootstrap администратора |

## 10. Структура проекта

```
src/main/java/ru/example/cashback_service_practice/
  auth/      — security, JWT, refresh в Redis, пользователи, аудит (REQUIRES_NEW)
  cashback/  — consumer покупок, правила (Redis+PostgreSQL), начисление, outbox, ClickHouse, отчёты, метрики
src/main/resources/
  application.yml, logback-spring.xml, db/migration/V1..V3
src/test/java/... — unit, интеграционные (Testcontainers), e2e
observability/     — Prometheus, Grafana provisioning
docker-compose.yml, Dockerfile
```

Выбранные решения и причины описаны в комментариях к соответствующим классам:
идемпотентность — `AccrualJdbcRepository`, `AccrualTransactionalService`; outbox — `OutboxService`,
`OutboxRelay`; кэш правил и refresh — `RuleService`, `RefreshTokenService`; аналитика —
`ClickHouseAnalyticsRepository`, `AnalyticsConsumer`; Kafka/DLT — `KafkaConfig`,
`PurchaseEventParser`; безопасность и аудит — `JwtService`, `SecurityConfig`, `AuditService`;
наблюдаемость — `ProcessingMetrics`, `KafkaLagMetrics`.
