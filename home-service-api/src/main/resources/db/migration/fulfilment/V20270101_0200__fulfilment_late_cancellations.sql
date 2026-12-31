-- Late cancellations (Plan P1.E1: "A late cancellation produces both the customer fee invoice and the
-- provider's share"; Design §7.5, §10.7; contracts/openapi/modules/fulfilment.yaml, LATE
-- CANCELLATION, LATE SKIP AND NO ACCESS). One row per applied skip or reschedule whose stored
-- cancellation or rescheduling evaluation charges the customer or compensates the provider. The
-- change request, agreement, occurrence, invoice, earning, assignment and provider IDs are opaque
-- here: those records are scheduling's, billing's, the ledger's, assignment's and provider's.
--
-- Exactly once: the row is inserted in the same transaction as the invoice and the earnings, and
-- UNIQUE (market_id, change_request_id) refuses a second one, so a redelivered or repeated event
-- never issues a second invoice. The earnings are idempotent by their own source key too.
-- fee_amount, fee_currency: the charge stored on the change request when it was requested (P0.22:
--   evaluated once), copied here as invoiced; null when the evaluation charged nothing.
-- invoice_id: the ADDITIONAL invoice issued for the fee, null without a fee.
-- fee_refusal: why billing refused to invoice the fee (INVOICE_NUMBERING_NOT_CONFIGURED, or
--   BILLING_REFUSED_ and billing's reason); the fee is then recorded uninvoiced, the shares are still
--   recorded, and a LATE_CANCELLATION_UNSETTLED alert is raised for finance, once, never retried.
--   A fee has either its invoice or its refusal.
CREATE TABLE fulfilment_late_cancellations (
    id                   uuid          PRIMARY KEY,
    market_id            uuid          NOT NULL REFERENCES markets (id),
    change_request_id    uuid          NOT NULL,
    agreement_id         uuid          NOT NULL,
    occurrence_id        uuid          NOT NULL,
    kind                 varchar(16)   NOT NULL CHECK (kind IN ('SKIP', 'RESCHEDULE')),
    fee_amount           numeric(19,4) CHECK (fee_amount > 0),
    fee_currency         char(3)       REFERENCES currencies (code),
    invoice_id           uuid,
    fee_refusal          varchar(64)   CHECK (fee_refusal ~ '^[A-Z][A-Z_]{0,63}$'),
    provider_compensated boolean       NOT NULL,
    applied_at           timestamptz   NOT NULL,
    version              bigint        NOT NULL,
    created_at           timestamptz   NOT NULL,
    updated_at           timestamptz   NOT NULL,
    UNIQUE (market_id, change_request_id),
    UNIQUE (id, market_id),
    CONSTRAINT fulfilment_late_cancellations_fee CHECK ((fee_amount IS NULL) = (fee_currency IS NULL)
        AND (fee_amount IS NULL) = (invoice_id IS NULL AND fee_refusal IS NULL)
        AND (invoice_id IS NULL OR fee_refusal IS NULL))
);

-- The provider's share of each assignment that was ACCEPTED on the occurrence, as the pay rules
-- gave it (ledger pay book, LATE_CANCELLATION_SHARE). outcome: EARNING_RECORDED (earning_id set),
-- or why nothing was recorded, so finance can see every share that was owed but not paid: the pay
-- book has no share rule for the assignment, the share came to zero, the pay facts or the stored
-- pay-book version could not be used, or the ledger refused the earning (LEDGER_REFUSED, with the
-- ledger's reason in refusal, and a LATE_CANCELLATION_UNSETTLED alert for finance). No amount is
-- copied here: the earning holds it.
CREATE TABLE fulfilment_late_cancellation_shares (
    id                     uuid        PRIMARY KEY,
    market_id              uuid        NOT NULL REFERENCES markets (id),
    late_cancellation_id   uuid        NOT NULL,
    assignment_id          uuid        NOT NULL,
    provider_id            uuid        NOT NULL,
    outcome                varchar(32) NOT NULL CHECK (outcome IN ('EARNING_RECORDED', 'NO_SHARE_RULE', 'ZERO_SHARE',
                               'PAY_FACTS_UNKNOWN', 'PAY_BOOK_NOT_USABLE', 'LEDGER_REFUSED')),
    earning_id             uuid,
    refusal                varchar(64) CHECK (refusal ~ '^[A-Z][A-Z_]{0,63}$'),
    version                bigint      NOT NULL,
    created_at             timestamptz NOT NULL,
    updated_at             timestamptz NOT NULL,
    UNIQUE (late_cancellation_id, assignment_id),
    FOREIGN KEY (late_cancellation_id, market_id) REFERENCES fulfilment_late_cancellations (id, market_id),
    CONSTRAINT fulfilment_late_cancellation_shares_earning CHECK ((outcome = 'EARNING_RECORDED') = (earning_id IS NOT NULL)),
    CONSTRAINT fulfilment_late_cancellation_shares_refusal CHECK ((outcome = 'LEDGER_REFUSED') = (refusal IS NOT NULL))
);
