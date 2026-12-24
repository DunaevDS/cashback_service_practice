-- Повторы проблемных outbox-событий с backoff, чтобы одна запись не блокировала остальные.
ALTER TABLE outbox_events
    ADD COLUMN attempts INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now();

DROP INDEX IF EXISTS idx_outbox_events_unsent;

CREATE INDEX idx_outbox_events_unsent
    ON outbox_events (next_attempt_at, id) WHERE sent_at IS NULL;
