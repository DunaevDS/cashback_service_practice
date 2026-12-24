-- Пользователи сервиса (аутентификация и авторизация).
CREATE TABLE users (
    id BIGSERIAL PRIMARY KEY,
    username VARCHAR(64) NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    role VARCHAR(32) NOT NULL DEFAULT 'USER',
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Баланс кешбэка. user_id — строковый идентификатор пользователя WB (или id локального пользователя).
CREATE TABLE wallets (
    user_id VARCHAR(128) PRIMARY KEY,
    balance NUMERIC(19, 2) NOT NULL DEFAULT 0 CHECK (balance >= 0),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Правила начисления: категория, промокод или их комбинация.
CREATE TABLE cashback_rules (
    id BIGSERIAL PRIMARY KEY,
    category VARCHAR(64),
    promo_code VARCHAR(64),
    percent NUMERIC(9, 4) NOT NULL CHECK (percent > 0 AND percent <= 100),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT chk_cashback_rules_target CHECK (category IS NOT NULL OR promo_code IS NOT NULL)
);

CREATE UNIQUE INDEX uq_cashback_rules_target
    ON cashback_rules (COALESCE(category, ''), COALESCE(promo_code, ''));

-- Идемпотентный журнал начислений: UNIQUE(purchase_id) защищает от двойного начисления.
CREATE TABLE cashback_accruals (
    id BIGSERIAL PRIMARY KEY,
    purchase_id VARCHAR(128) NOT NULL UNIQUE,
    user_id VARCHAR(128) NOT NULL,
    purchase_amount NUMERIC(19, 2) NOT NULL,
    category VARCHAR(64) NOT NULL,
    promo_code VARCHAR(64),
    percent NUMERIC(9, 4) NOT NULL,
    cashback_amount NUMERIC(19, 2) NOT NULL,
    status VARCHAR(16) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_cashback_accruals_user_occurred
    ON cashback_accruals (user_id, occurred_at);

-- Transactional outbox: события пополнения баланса и аналитики пишутся в той же транзакции.
CREATE TABLE outbox_events (
    id BIGSERIAL PRIMARY KEY,
    event_id UUID NOT NULL UNIQUE,
    aggregate_type VARCHAR(64) NOT NULL,
    aggregate_id VARCHAR(128) NOT NULL,
    event_type VARCHAR(64) NOT NULL,
    topic VARCHAR(128) NOT NULL,
    partition_key VARCHAR(128) NOT NULL,
    payload JSONB NOT NULL,
    trace_parent VARCHAR(64),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    sent_at TIMESTAMPTZ
);

CREATE INDEX idx_outbox_events_unsent
    ON outbox_events (id) WHERE sent_at IS NULL;

-- Аудит действий аутентификации, пишется через REQUIRES_NEW.
CREATE TABLE audit_log (
    id BIGSERIAL PRIMARY KEY,
    event_type VARCHAR(64) NOT NULL,
    user_id BIGINT,
    username VARCHAR(64),
    details TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_audit_log_created_at
    ON audit_log (created_at);
