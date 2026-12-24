-- Payment intents and payment attempts (Plan P0.28; Design §10.1, §10.2, §10.5, §10.11, §15.5, §15.7).
--
-- A payment intent is raised against one or more invoices of one payer (never directly against an
-- order, Design §10.11) and fixes the amount and currency. Each try at paying it is a payment
-- attempt with a gateway and an idempotency key. Only one attempt of an intent can succeed (§10.5):
-- the partial unique index payment_attempts_one_success enforces it in the database, whatever the
-- application does.
--
-- Every table is market-scoped: market_id plus the BaseEntity columns (id, version, created_at,
-- updated_at). Rows that belong to an intent belong to the intent's market, and an intent's invoices
-- are in its market: the composite foreign keys enforce it.
--
-- Status columns hold the state of the intent and attempt transition tables (PaymentIntentLifecycle,
-- PaymentAttemptLifecycle); every change goes through them and is recorded in status_history, so no
-- CHECK here repeats which transitions are allowed.
--
-- Raw gateway webhooks are stored by the shared webhook inbox (shared_webhook_inbox), redacted, not
-- here.

CREATE TABLE payment_intents (
    id                 uuid          PRIMARY KEY,
    market_id          uuid          NOT NULL REFERENCES markets (id),
    payer_customer_id  uuid          NOT NULL,
    status             varchar(20)   NOT NULL
        CHECK (status IN ('OPEN', 'EXPIRED', 'PAID', 'ALLOCATED', 'ALLOCATION_REFUSED')),
    amount             numeric(19,4) NOT NULL CHECK (amount > 0),
    amount_currency    char(3)       NOT NULL REFERENCES currencies (code),
    expires_at         timestamptz   NOT NULL,
    -- The one attempt that succeeded, once the intent is paid.
    paid_attempt_id    uuid,
    paid_at            timestamptz,
    -- Why billing refused to allocate the payment (a BillingRefusedException reason), if it did.
    allocation_refusal varchar(40),
    version            bigint        NOT NULL,
    created_at         timestamptz   NOT NULL,
    updated_at         timestamptz   NOT NULL,
    UNIQUE (id, market_id),
    CHECK ((paid_attempt_id IS NULL) = (paid_at IS NULL)),
    CHECK ((status IN ('OPEN', 'EXPIRED')) = (paid_attempt_id IS NULL)),
    CHECK ((status = 'ALLOCATION_REFUSED') = (allocation_refusal IS NOT NULL))
);
CREATE INDEX payment_intents_market_status ON payment_intents (market_id, status);

-- The invoices an intent pays, and how much of each. Fixed when the intent is created: together
-- exactly the intent's amount (checked by the application, which creates both in one transaction).
CREATE TABLE payment_intent_invoices (
    id               uuid          PRIMARY KEY,
    market_id        uuid          NOT NULL REFERENCES markets (id),
    intent_id        uuid          NOT NULL,
    invoice_id       uuid          NOT NULL,
    amount           numeric(19,4) NOT NULL CHECK (amount > 0),
    amount_currency  char(3)       NOT NULL REFERENCES currencies (code),
    version          bigint        NOT NULL,
    created_at       timestamptz   NOT NULL,
    updated_at       timestamptz   NOT NULL,
    UNIQUE (market_id, intent_id, invoice_id),
    FOREIGN KEY (intent_id, market_id) REFERENCES payment_intents (id, market_id),
    FOREIGN KEY (invoice_id, market_id) REFERENCES invoices (id, market_id)
);
CREATE INDEX payment_intent_invoices_market_invoice ON payment_intent_invoices (market_id, invoice_id);

-- One try at paying an intent, through one gateway. The attempt row is committed (status CREATED)
-- before the gateway is called, so a retry with the same idempotency key finds it and never starts a
-- second charge. The attempt's ID is the merchant reference and the gateway idempotency key sent to
-- the gateway.
CREATE TABLE payment_attempts (
    id                     uuid          PRIMARY KEY,
    market_id              uuid          NOT NULL REFERENCES markets (id),
    intent_id              uuid          NOT NULL,
    status                 varchar(20)   NOT NULL
        CHECK (status IN ('CREATED', 'PENDING', 'SUCCEEDED', 'FAILED', 'DUPLICATE')),
    -- The payment method code (market configuration), and the gateway the routing chose for it.
    method                 varchar(40)   NOT NULL CHECK (method ~ '^[a-z0-9][a-z0-9-]*$'),
    gateway                varchar(40)   NOT NULL CHECK (gateway ~ '^[a-z0-9][a-z0-9-]*$'),
    -- The client's idempotency key: the same key on the same intent is the same attempt.
    idempotency_key        varchar(100)  NOT NULL CHECK (length(idempotency_key) > 0),
    -- The gateway's own transaction ID, once it is known.
    gateway_transaction_id varchar(100),
    -- Where the customer completes the payment (a hosted checkout page), if the gateway gave one.
    checkout_url           varchar(2000),
    -- A short code from the gateway when it refused or failed the attempt. Never personal data.
    failure_code           varchar(60),
    confirmed_at           timestamptz,
    version                bigint        NOT NULL,
    created_at             timestamptz   NOT NULL,
    updated_at             timestamptz   NOT NULL,
    UNIQUE (id, market_id),
    UNIQUE (id, intent_id),
    UNIQUE (market_id, intent_id, idempotency_key),
    FOREIGN KEY (intent_id, market_id) REFERENCES payment_intents (id, market_id),
    CHECK ((status IN ('SUCCEEDED', 'DUPLICATE')) = (confirmed_at IS NOT NULL))
);
CREATE INDEX payment_attempts_market_intent ON payment_attempts (market_id, intent_id, created_at);

-- Design §10.5: "only one attempt can succeed for each intent". Two concurrent confirmations of two
-- attempts of one intent cannot both commit SUCCEEDED: the second fails here, whatever the
-- application's locking did.
CREATE UNIQUE INDEX payment_attempts_one_success ON payment_attempts (intent_id) WHERE status = 'SUCCEEDED';

-- The intent's successful attempt is one of its own attempts (and so in its market).
ALTER TABLE payment_intents
    ADD CONSTRAINT payment_intents_paid_attempt
        FOREIGN KEY (paid_attempt_id, id) REFERENCES payment_attempts (id, intent_id);
