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
--
-- open_invoice_id is the invoice while the intent is OPEN, and NULL once it is paid or expired: the
-- unique constraint lets an invoice have at most one open intent, so two checkouts for one invoice
-- cannot both be paid (a second concurrent intent fails here). The application clears it with the
-- intent's transition out of OPEN, and the constraint triggers below refuse to commit any other
-- state: an open slot belongs to an OPEN intent.
CREATE TABLE payment_intent_invoices (
    id               uuid          PRIMARY KEY,
    market_id        uuid          NOT NULL REFERENCES markets (id),
    intent_id        uuid          NOT NULL,
    invoice_id       uuid          NOT NULL,
    amount           numeric(19,4) NOT NULL CHECK (amount > 0),
    amount_currency  char(3)       NOT NULL REFERENCES currencies (code),
    open_invoice_id  uuid          CHECK (open_invoice_id IS NULL OR open_invoice_id = invoice_id),
    version          bigint        NOT NULL,
    created_at       timestamptz   NOT NULL,
    updated_at       timestamptz   NOT NULL,
    UNIQUE (market_id, intent_id, invoice_id),
    CONSTRAINT payment_intent_invoices_one_open_intent UNIQUE (market_id, open_invoice_id),
    FOREIGN KEY (intent_id, market_id) REFERENCES payment_intents (id, market_id),
    FOREIGN KEY (invoice_id, market_id) REFERENCES invoices (id, market_id)
);
CREATE INDEX payment_intent_invoices_market_invoice ON payment_intent_invoices (market_id, invoice_id);

-- "open_invoice_id is set only while the intent is OPEN" spans two tables, so no CHECK can say it.
-- Two constraint triggers check it instead, deferred to commit so the intent's status and its shares
-- can change in either order within the transaction: an intent leaving OPEN with a share still
-- holding a slot, or a share taking a slot for an intent that is not OPEN, fails the commit.
CREATE FUNCTION payment_intent_open_slot_check() RETURNS trigger
    LANGUAGE plpgsql
AS $$
DECLARE
    checked uuid;
    violating uuid;
BEGIN
    -- NEW has the columns of the table that fired; read only the ones it has.
    IF TG_TABLE_NAME = 'payment_intents' THEN
        checked := NEW.id;
    ELSE
        checked := NEW.intent_id;
    END IF;
    -- The rows as they are at commit, not as the event left them: a later change in the same
    -- transaction may have put them right.
    SELECT i.id INTO violating
    FROM payment_intents i
    JOIN payment_intent_invoices s ON s.intent_id = i.id AND s.market_id = i.market_id
    WHERE i.id = checked
      AND i.market_id = NEW.market_id
      AND i.status <> 'OPEN'
      AND s.open_invoice_id IS NOT NULL
    LIMIT 1;
    IF violating IS NOT NULL THEN
        RAISE EXCEPTION 'payment intent % is not OPEN but still holds an open invoice slot', violating
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payment_intent_invoices_open_slot';
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER payment_intents_open_slot
    AFTER INSERT OR UPDATE OF status ON payment_intents
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION payment_intent_open_slot_check();

CREATE CONSTRAINT TRIGGER payment_intent_invoices_open_slot
    AFTER INSERT OR UPDATE OF open_invoice_id ON payment_intent_invoices
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION payment_intent_open_slot_check();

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
    -- A success the gateway reported for another amount or currency than the intent's (Design
    -- §10.10: an amount mismatch, for the reconciliation exception queue). The attempt stays
    -- unconfirmed. The gateway's report as received: an untrusted outside value, not an amount the
    -- platform charges, so it is neither rounded to the currency nor tied to the currencies table
    -- (a gateway may report a code the platform does not know).
    reported_amount        numeric,
    reported_currency      varchar(3),
    amount_mismatch_at     timestamptz,
    version                bigint        NOT NULL,
    created_at             timestamptz   NOT NULL,
    updated_at             timestamptz   NOT NULL,
    UNIQUE (id, market_id),
    UNIQUE (id, intent_id),
    UNIQUE (market_id, intent_id, idempotency_key),
    FOREIGN KEY (intent_id, market_id) REFERENCES payment_intents (id, market_id),
    CHECK ((status IN ('SUCCEEDED', 'DUPLICATE')) = (confirmed_at IS NOT NULL)),
    CHECK ((reported_amount IS NULL) = (reported_currency IS NULL)),
    CHECK (reported_amount IS NULL OR amount_mismatch_at IS NOT NULL)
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
