-- Notifications core (Design §11): versioned templates, notifications and their deliveries (the
-- delivery log), and customer channel preferences. Every table is market-scoped.
--
-- Channels: SMS, PUSH, EMAIL and IN_APP. WhatsApp and Telegram (Design §11) are added with their
-- adapters, behind feature flags.

-- Templates per notification type, channel, language and market, versioned. A published text is
-- never changed: a change is a new template_version, and the triggers below reject UPDATE, DELETE
-- and TRUNCATE, as status_history does. A template is only in a language its market offers. The current version is the highest one already
-- in effect. Bodies use ICU MessageFormat placeholders, as packages/i18n does. needs_review is true
-- for AI-written text until a native speaker has checked it (AGENTS.md section 7).
CREATE TABLE notification_templates (
    id                uuid         PRIMARY KEY,
    market_id         uuid         NOT NULL REFERENCES markets (id),
    notification_type varchar(100) NOT NULL CHECK (notification_type ~ '^[a-z][a-z0-9]*([-.][a-z0-9]+)*$'),
    channel           varchar(20)  NOT NULL CHECK (channel IN ('SMS', 'PUSH', 'EMAIL', 'IN_APP')),
    language_code     varchar(35)  NOT NULL,
    template_version  integer      NOT NULL CHECK (template_version > 0),
    subject           text,
    body              text         NOT NULL,
    needs_review      boolean      NOT NULL,
    effective_from    timestamptz  NOT NULL,
    version           bigint       NOT NULL,
    created_at        timestamptz  NOT NULL,
    updated_at        timestamptz  NOT NULL,
    UNIQUE (market_id, notification_type, channel, language_code, template_version),
    -- For the deliveries' same-market foreign key.
    UNIQUE (id, market_id),
    CONSTRAINT notification_templates_language_offered
        FOREIGN KEY (market_id, language_code) REFERENCES market_languages (market_id, language_code),
    -- An email needs a subject line.
    CHECK (channel <> 'EMAIL' OR subject IS NOT NULL)
);

-- One notification per (source event, notification type, recipient): the idempotency key of
-- dispatch. Dispatching the same event again finds this row and sends nothing new. No personal
-- data: the recipient is an ID, and the template arguments are not stored.
CREATE TABLE notifications (
    id                uuid         PRIMARY KEY,
    market_id         uuid         NOT NULL REFERENCES markets (id),
    source_event_id   uuid         NOT NULL,
    notification_type varchar(100) NOT NULL,
    recipient_type    varchar(20)  NOT NULL CHECK (recipient_type IN ('CUSTOMER', 'PROVIDER')),
    recipient_id      uuid         NOT NULL,
    critical          boolean      NOT NULL,
    language_code     varchar(35)  NOT NULL REFERENCES languages (code),
    version           bigint       NOT NULL,
    created_at        timestamptz  NOT NULL,
    updated_at        timestamptz  NOT NULL,
    UNIQUE (market_id, source_event_id, notification_type, recipient_type, recipient_id),
    -- For the deliveries' same-market foreign key.
    UNIQUE (id, market_id)
);

-- The delivery log: one row per notification and channel, committed PENDING before the channel
-- adapter is called. Its id is the provider's idempotency key. Status changes go through the
-- communications.delivery transition table and are recorded in status_history.
--
-- subject and body hold the rendered text only while it may still be sent (PENDING or RETRYING),
-- and are erased when the delivery is SENT or FAILED.
-- OPEN-QUESTION (https://github.com/zekariass/home-service/issues/24): whether, and for how long,
-- the rendered text may be kept for the communication log (Design §8.4, §13.1 retention periods)
-- is not settled; until it is, it is not kept.
CREATE TABLE notification_deliveries (
    id                  uuid         PRIMARY KEY,
    market_id           uuid         NOT NULL REFERENCES markets (id),
    notification_id     uuid         NOT NULL,
    channel             varchar(20)  NOT NULL CHECK (channel IN ('SMS', 'PUSH', 'EMAIL', 'IN_APP')),
    template_id         uuid         NOT NULL,
    status              varchar(20)  NOT NULL CHECK (status IN ('PENDING', 'SENT', 'DELIVERED', 'FAILED', 'RETRYING')),
    subject             text,
    body                text,
    -- Attempts started so far. An attempt is claimed (attempts + 1, claimed_until set) and committed
    -- before the adapter is called, so a redelivery or a second instance cannot send it again.
    attempts            integer      NOT NULL CHECK (attempts >= 0),
    claimed_until       timestamptz,
    next_attempt_at     timestamptz,
    provider_message_id varchar(200),
    failure_reason      varchar(100),
    sent_at             timestamptz,
    delivered_at        timestamptz,
    failed_at           timestamptz,
    version             bigint       NOT NULL,
    created_at          timestamptz  NOT NULL,
    updated_at          timestamptz  NOT NULL,
    UNIQUE (notification_id, channel),
    -- A delivery belongs to a notification and a template of its own market.
    FOREIGN KEY (notification_id, market_id) REFERENCES notifications (id, market_id),
    FOREIGN KEY (template_id, market_id) REFERENCES notification_templates (id, market_id),
    CHECK (status IN ('PENDING', 'RETRYING') OR (subject IS NULL AND body IS NULL)),
    CHECK (status NOT IN ('PENDING', 'RETRYING') OR body IS NOT NULL)
);

CREATE FUNCTION communications_reject_template_change() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION '% is append-only: % is not allowed; publish a new template_version', TG_TABLE_NAME, TG_OP
        USING ERRCODE = 'restrict_violation';
END;
$$;

CREATE TRIGGER notification_templates_append_only
    BEFORE UPDATE OR DELETE ON notification_templates
    FOR EACH ROW EXECUTE FUNCTION communications_reject_template_change();

CREATE TRIGGER notification_templates_no_truncate
    BEFORE TRUNCATE ON notification_templates
    FOR EACH STATEMENT EXECUTE FUNCTION communications_reject_template_change();

-- A customer's choice per channel. A missing row means the configured default
-- (home-service.communications.policy.default-enabled-channels). The in-app inbox is always on
-- (Design §11), so it has no row.
CREATE TABLE customer_notification_preferences (
    id          uuid        PRIMARY KEY,
    market_id   uuid        NOT NULL REFERENCES markets (id),
    customer_id uuid        NOT NULL,
    channel     varchar(20) NOT NULL CHECK (channel IN ('SMS', 'PUSH', 'EMAIL')),
    enabled     boolean     NOT NULL,
    version     bigint      NOT NULL,
    created_at  timestamptz NOT NULL,
    updated_at  timestamptz NOT NULL,
    UNIQUE (market_id, customer_id, channel)
);
