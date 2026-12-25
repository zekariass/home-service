-- Checkout, payment links and retries without duplicate charges (Plan P1.D1; contract billing.yaml,
-- Design §6.2, §6.3, §10.1, §10.5, §15.5).
--
-- Every new table is market-scoped: market_id plus the BaseEntity columns (id, version, created_at,
-- updated_at), with composite foreign keys so rows of one market only reference that market's rows.
-- Status columns hold the state of a transition table (PaymentLinkLifecycle, PaymentIntentLifecycle,
-- PaymentAttemptLifecycle); every change goes through it and is recorded in status_history.

-- An intent can now be CANCELLED: its invoice no longer owes what it pays, and a checkout raised a new
-- one. Like EXPIRED, it was never paid, and a late success can still pay it (CANCELLED -pay-> PAID).
ALTER TABLE payment_intents DROP CONSTRAINT payment_intents_status_check;
ALTER TABLE payment_intents ADD CONSTRAINT payment_intents_status_check
    CHECK (status IN ('OPEN', 'EXPIRED', 'PAID', 'ALLOCATED', 'ALLOCATION_REFUSED', 'CANCELLED'));
ALTER TABLE payment_intents DROP CONSTRAINT payment_intents_check1;
ALTER TABLE payment_intents ADD CONSTRAINT payment_intents_paid_attempt_iff_paid
    CHECK ((status IN ('OPEN', 'EXPIRED', 'CANCELLED')) = (paid_attempt_id IS NULL));

-- A payment link: a signed, expiring credential for the checkout of ONE invoice (contract billing.yaml,
-- "PAYMENT-LINK TOKEN"). The token itself is never stored, nor any reversible copy of it: only its
-- HMAC-SHA256 under a server key, with that key's ID so keys can be rotated. A copy of this table
-- cannot be used as a link. The invoice, market, expiry and revocation are here, so a token cannot be
-- edited to name another invoice, and expiry and revocation are checked on every request.
--
-- A token names its market, so it is looked up across markets by (token_key_id, token_hash), which is
-- unique over all markets (PaymentLinkRepository's one unscoped query).
CREATE TABLE payment_links (
    id                       uuid         PRIMARY KEY,
    market_id                uuid         NOT NULL REFERENCES markets (id),
    invoice_id               uuid         NOT NULL,
    status                   varchar(20)  NOT NULL CHECK (status IN ('ACTIVE', 'EXPIRED', 'REVOKED')),
    origin                   varchar(20)  NOT NULL CHECK (origin IN ('STAFF', 'PAYMENT_REMINDER')),
    -- The staff user who created it, for a STAFF link.
    created_by_staff_user_id uuid,
    token_key_id             varchar(40)  NOT NULL,
    token_hash               bytea        NOT NULL CHECK (length(token_hash) = 32),
    expires_at               timestamptz  NOT NULL,
    -- When its checkout was last read: best-effort (link-preview bots may set it too).
    last_opened_at           timestamptz,
    revoked_at               timestamptz,
    revocation_reason        varchar(30)
        CHECK (revocation_reason IN ('SENT_TO_WRONG_RECIPIENT', 'REPLACED', 'CUSTOMER_REQUEST', 'OTHER')),
    version                  bigint       NOT NULL,
    created_at               timestamptz  NOT NULL,
    updated_at               timestamptz  NOT NULL,
    UNIQUE (id, market_id),
    CONSTRAINT payment_links_token UNIQUE (token_key_id, token_hash),
    FOREIGN KEY (invoice_id, market_id) REFERENCES invoices (id, market_id),
    CHECK ((origin = 'STAFF') = (created_by_staff_user_id IS NOT NULL)),
    CHECK ((status = 'REVOKED') = (revoked_at IS NOT NULL)),
    CHECK ((revoked_at IS NULL) = (revocation_reason IS NULL))
);
CREATE INDEX payment_links_market_invoice ON payment_links (market_id, invoice_id, created_at);

-- What an attempt now records when it starts:
-- - payment_link_id: the link it was started through (channel PAYMENT_LINK), or NULL (SIGNED_IN).
-- - customer_action: how the customer completes it, from the method's configuration at that time.
-- - customer_action_expires_at: the end of the customer's countdown, for APPROVE_ON_PHONE methods.
-- - phone_number_masked: the prompted number with every digit but the last two masked. The number
--   itself is never stored; phone_number_pseudonym is its HMAC-SHA256 under a server key, only to
--   count prompts per number and the different numbers one link prompts (Q9, Q10).
ALTER TABLE payment_attempts
    ADD COLUMN payment_link_id            uuid,
    ADD COLUMN customer_action            varchar(20) CHECK (customer_action IN ('REDIRECT', 'APPROVE_ON_PHONE')),
    ADD COLUMN customer_action_expires_at timestamptz,
    ADD COLUMN phone_number_masked        varchar(20),
    ADD COLUMN phone_number_pseudonym     bytea CHECK (length(phone_number_pseudonym) = 32),
    ADD CONSTRAINT payment_attempts_payment_link
        FOREIGN KEY (payment_link_id, market_id) REFERENCES payment_links (id, market_id),
    ADD CONSTRAINT payment_attempts_phone_number
        CHECK ((phone_number_masked IS NULL) = (phone_number_pseudonym IS NULL));
-- Attempts recorded before this migration: a hosted page if the gateway gave one, else a prompt.
UPDATE payment_attempts
SET customer_action = CASE WHEN checkout_url IS NULL THEN 'APPROVE_ON_PHONE' ELSE 'REDIRECT' END;
ALTER TABLE payment_attempts ALTER COLUMN customer_action SET NOT NULL;
CREATE INDEX payment_attempts_market_link ON payment_attempts (market_id, payment_link_id)
    WHERE payment_link_id IS NOT NULL;
CREATE INDEX payment_attempts_market_phone ON payment_attempts (market_id, phone_number_pseudonym, created_at)
    WHERE phone_number_pseudonym IS NOT NULL;

-- An attempt can now be EXPIRED: the gateway still had no record of it on the verify timer's last
-- try, after the grace period (confirm-not-found). It was never confirmed, so it has no confirmed_at.
ALTER TABLE payment_attempts DROP CONSTRAINT payment_attempts_status_check;
ALTER TABLE payment_attempts ADD CONSTRAINT payment_attempts_status_check
    CHECK (status IN ('CREATED', 'PENDING', 'SUCCEEDED', 'FAILED', 'DUPLICATE', 'EXPIRED'));

-- The Idempotency-Key of a checkout request (contract billing.yaml, "RETRY, CHANGE OF METHOD AND NO
-- DUPLICATE CHARGES"; fulfilment.yaml's IdempotencyKey). The key belongs to the CALLER (the signed-in
-- customer, the payment link or the staff user) and the operation, not to an intent: it resolves to
-- the original attempt (or link) whichever intent is current, so a retry never starts a second
-- charge. The body is kept only as an HMAC-SHA256 fingerprint under a server key (with its key ID),
-- so neither a token nor a phone number is here. handling_until marks a request still being handled:
-- a repeat before then is answered 409 idempotency-request-in-progress. A key can be used again
-- after expires_at.
CREATE TABLE payment_idempotency_keys (
    id                 uuid        PRIMARY KEY,
    market_id          uuid        NOT NULL REFERENCES markets (id),
    -- 'customer:<account ID>', 'payment-link:<link ID>' or 'staff:<staff user ID>'.
    caller             varchar(60) NOT NULL CHECK (caller ~ '^(customer|payment-link|staff):[0-9a-f-]{36}$'),
    operation          varchar(40) NOT NULL CHECK (operation ~ '^[a-z][a-z-]*$'),
    idempotency_key    varchar(64) NOT NULL CHECK (idempotency_key ~ '^[A-Za-z0-9-]{16,64}$'),
    fingerprint_key_id varchar(40) NOT NULL,
    fingerprint        bytea       NOT NULL CHECK (length(fingerprint) = 32),
    attempt_id         uuid,
    payment_link_id    uuid,
    handling_until     timestamptz,
    expires_at         timestamptz NOT NULL,
    version            bigint      NOT NULL,
    created_at         timestamptz NOT NULL,
    updated_at         timestamptz NOT NULL,
    CONSTRAINT payment_idempotency_keys_key UNIQUE (market_id, caller, operation, idempotency_key),
    FOREIGN KEY (attempt_id, market_id) REFERENCES payment_attempts (id, market_id),
    FOREIGN KEY (payment_link_id, market_id) REFERENCES payment_links (id, market_id),
    CHECK ((attempt_id IS NULL) <> (payment_link_id IS NULL))
);
