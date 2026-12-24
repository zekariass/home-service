-- Webhook inbox (P0.10, Design §15.8, §10.10, §15.5): inbound gateway and messaging webhooks are
-- stored raw (with sensitive fields redacted), acknowledged at once, and processed asynchronously
-- with retries. The unique (source, external_event_id) makes a redelivered webhook a duplicate.
CREATE TABLE shared_webhook_inbox
(
    id                UUID                     NOT NULL PRIMARY KEY,
    -- Who sent it, for example 'chapa' or 'telebirr'. Selects the WebhookHandler.
    source            TEXT                     NOT NULL,
    -- The sender's own ID for the event, used to detect duplicates.
    external_event_id TEXT                     NOT NULL,
    -- The market the webhook belongs to, as the gateway adapter resolved it (for example from the
    -- endpoint or the credentials that verified it) before storing it. The handler runs in it.
    market_id         UUID                     NOT NULL,
    -- Selected request headers, after redaction.
    headers           JSONB                    NOT NULL DEFAULT '{}'::jsonb,
    -- The request body as received, after redaction.
    payload           TEXT                     NOT NULL,
    -- SHA-256 (hex) of the body as received, before redaction. A redelivery with another body
    -- under the same event ID is reported, not stored.
    payload_sha256    TEXT                     NOT NULL,
    received_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    status            TEXT                     NOT NULL
        CONSTRAINT shared_webhook_inbox_status_check CHECK (status IN ('RECEIVED', 'PROCESSED', 'DEAD')),
    attempts          INT                      NOT NULL DEFAULT 0,
    next_attempt_at   TIMESTAMP WITH TIME ZONE NOT NULL,
    last_error        TEXT,
    locked_by         TEXT,
    locked_until      TIMESTAMP WITH TIME ZONE,
    processed_at      TIMESTAMP WITH TIME ZONE,
    CONSTRAINT shared_webhook_inbox_source_event_key UNIQUE (source, external_event_id)
);
CREATE INDEX shared_webhook_inbox_due_idx ON shared_webhook_inbox (next_attempt_at) WHERE status = 'RECEIVED';
-- Dead messages, for the homeservice.inbox.dead gauge and Admin.
CREATE INDEX shared_webhook_inbox_dead_idx ON shared_webhook_inbox (id) WHERE status = 'DEAD';
