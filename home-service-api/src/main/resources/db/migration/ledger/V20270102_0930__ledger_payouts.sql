-- Payouts, first half (P1.F2-1; ledger.yaml PAYOUTS): providers' payout methods, payout batches with
-- a second approver, their items, and the BANK_FILE channel (export and result upload). The
-- transfer channel (dispatch, webhook, status check) is P1.F2-2.
--
-- Tables
--   ledger_payout_methods         where a provider wants to be paid: ACTIVE (at most one per provider
--                                 in a market) or REPLACED (kept as the record of where earlier
--                                 payouts went). Only the status, replaced_at, version and updated_at
--                                 ever change (trigger), so an item's destination never moves.
--   ledger_payout_batches         one batch per channel and run: PENDING_APPROVAL, APPROVED,
--                                 PROCESSING, COMPLETED, REJECTED or CANCELLED. The checker is never
--                                 the maker, the exporter never the maker, the uploader never the
--                                 exporter (CHECKs, Design §9.2).
--   ledger_payout_items           one item per provider in a batch: PENDING, SENT, PAID, FAILED or
--                                 CANCELLED, paying amount = earnings + tips.
--   ledger_payout_item_earnings   the earnings an item pays (their net when it was created).
--   ledger_payout_item_tips       the tip shares an item pays: the ledger's tip-received transaction
--                                 and the tip share it was posted for.
--   ledger_idempotency_keys       the Idempotency-Keys of addMyPayoutMethod and
--                                 createAdminPayoutBatch: the record the first request created.
--
-- An earning or a tip share is in at most one item that is not released: a link row is released
-- (released_at set) when its item becomes FAILED or CANCELLED, and the unique indexes below cover the
-- rest (PENDING, SENT and PAID items), so two batches can never take the same earning or tip share.
--
-- ACCOUNT NUMBERS. OPEN-QUESTION: (P1.F2-C implementation note, ACCOUNT NUMBERS ARE SENSITIVE) the
-- contract asks for account numbers and names encrypted at the application level; the codebase has no
-- shared encryption or key facility yet. Placeholder: NOT ENCRYPTED. account_number is stored in plain
-- text, marked by its column comment, read only to write a bank file, never returned (responses show
-- account_number_ending), logged, audited or put in the status history or events (Follow-ups: an
-- encryption facility, then a migration that encrypts this column).

CREATE TABLE ledger_payout_methods (
    id                    uuid        PRIMARY KEY,
    market_id             uuid        NOT NULL REFERENCES markets (id),
    provider_id           uuid        NOT NULL,
    status                text        NOT NULL CHECK (status IN ('ACTIVE', 'REPLACED')),
    channel_code          text        NOT NULL,
    channel_kind          text        NOT NULL
        CHECK (channel_kind IN ('GATEWAY_TRANSFER', 'MOBILE_MONEY', 'BANK_TRANSFER', 'BANK_FILE')),
    institution_code      text,
    account_name          text        NOT NULL,
    account_number        text        NOT NULL,
    account_number_ending text        NOT NULL,
    created_by            uuid        NOT NULL,
    usable_from           timestamptz NOT NULL,
    replaced_at           timestamptz,
    status_changed_at     timestamptz NOT NULL,
    version               bigint      NOT NULL,
    created_at            timestamptz NOT NULL,
    updated_at            timestamptz NOT NULL,
    CONSTRAINT ledger_payout_methods_market UNIQUE (id, market_id),
    CONSTRAINT ledger_payout_methods_replaced CHECK ((status = 'REPLACED') = (replaced_at IS NOT NULL)),
    -- A bank file must never start a spreadsheet formula (ledger.yaml ACCOUNT NUMBERS ARE SENSITIVE).
    CONSTRAINT ledger_payout_methods_name_not_formula CHECK (
        length(account_name) BETWEEN 1 AND 100 AND account_name !~ '^[-=+@\t\r\n]'),
    CONSTRAINT ledger_payout_methods_number_format CHECK (account_number ~ '^[+]?[A-Za-z0-9]{6,34}$'),
    CONSTRAINT ledger_payout_methods_plus_only_mobile_money CHECK (
        account_number NOT LIKE '+%' OR channel_kind = 'MOBILE_MONEY'),
    CONSTRAINT ledger_payout_methods_ending CHECK (account_number_ending = right(account_number, 4))
);

COMMENT ON COLUMN ledger_payout_methods.account_number IS
    'NOT ENCRYPTED (OPEN-QUESTION, P1.F2-C): sensitive; read only to write a bank file, never returned, logged or audited';

CREATE UNIQUE INDEX ledger_payout_methods_one_active ON ledger_payout_methods (market_id, provider_id)
    WHERE status = 'ACTIVE';

CREATE INDEX ledger_payout_methods_provider_idx ON ledger_payout_methods (market_id, provider_id, created_at DESC, id DESC);

-- A method's destination never changes: an item keeps the one it was created with. (A method an item
-- uses cannot be deleted: the items' foreign key refuses it.)
CREATE FUNCTION ledger_payout_methods_guard_change() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF (NEW.id, NEW.market_id, NEW.provider_id, NEW.channel_code, NEW.channel_kind, NEW.institution_code,
        NEW.account_name, NEW.account_number, NEW.account_number_ending, NEW.created_by, NEW.usable_from,
        NEW.created_at)
       IS DISTINCT FROM
       (OLD.id, OLD.market_id, OLD.provider_id, OLD.channel_code, OLD.channel_kind, OLD.institution_code,
        OLD.account_name, OLD.account_number, OLD.account_number_ending, OLD.created_by, OLD.usable_from,
        OLD.created_at) THEN
        RAISE EXCEPTION 'ledger_payout_methods: only the status of a payout method can change'
            USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.status = 'REPLACED' THEN
        RAISE EXCEPTION 'ledger_payout_methods: a REPLACED method cannot change'
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER ledger_payout_methods_guarded
    BEFORE UPDATE ON ledger_payout_methods
    FOR EACH ROW EXECUTE FUNCTION ledger_payout_methods_guard_change();

CREATE TABLE ledger_payout_batches (
    id                  uuid          PRIMARY KEY,
    market_id           uuid          NOT NULL REFERENCES markets (id),
    reference           varchar(16)   NOT NULL,
    status              text          NOT NULL CHECK (status IN (
                            'PENDING_APPROVAL', 'APPROVED', 'PROCESSING', 'COMPLETED', 'REJECTED', 'CANCELLED')),
    channel_code        text          NOT NULL,
    channel_kind        text          NOT NULL
        CHECK (channel_kind IN ('GATEWAY_TRANSFER', 'MOBILE_MONEY', 'BANK_TRANSFER', 'BANK_FILE')),
    period_end          date          NOT NULL,
    currency            char(3)       NOT NULL REFERENCES currencies (code),
    created_by          uuid          NOT NULL,
    decided_by          uuid,
    decided_at          timestamptz,
    decision_note       text,
    cancelled_by        uuid,
    cancelled_at        timestamptz,
    cancellation_note   text,
    exported_by         uuid,
    exported_at         timestamptz,
    results_uploaded_by uuid,
    results_uploaded_at timestamptz,
    started_at          timestamptz,
    completed_at        timestamptz,
    status_changed_at   timestamptz   NOT NULL,
    version             bigint        NOT NULL,
    created_at          timestamptz   NOT NULL,
    updated_at          timestamptz   NOT NULL,
    CONSTRAINT ledger_payout_batches_reference UNIQUE (market_id, reference),
    CONSTRAINT ledger_payout_batches_market UNIQUE (id, market_id),
    -- Maker-checker (Design §9.2; ledger.yaml MAKER-CHECKER): the checker is never the maker.
    CONSTRAINT ledger_payout_batches_checker_not_maker CHECK (decided_by IS DISTINCT FROM created_by),
    -- Separation of duties (ledger.yaml SEPARATION OF DUTIES).
    CONSTRAINT ledger_payout_batches_exporter_not_maker CHECK (exported_by IS DISTINCT FROM created_by),
    CONSTRAINT ledger_payout_batches_uploader_not_exporter CHECK (
        results_uploaded_by IS NULL OR results_uploaded_by IS DISTINCT FROM exported_by),
    CONSTRAINT ledger_payout_batches_decided CHECK (
        (status = 'PENDING_APPROVAL') = (decided_by IS NULL AND decided_at IS NULL)),
    -- No batch is paid before a second approver approved it: it is never started without a decision.
    CONSTRAINT ledger_payout_batches_started_after_approval CHECK (
        started_at IS NULL OR (decided_by IS NOT NULL AND status IN ('PROCESSING', 'COMPLETED'))),
    CONSTRAINT ledger_payout_batches_exported_bank_file CHECK (exported_by IS NULL OR channel_kind = 'BANK_FILE')
);

CREATE INDEX ledger_payout_batches_created_idx ON ledger_payout_batches (market_id, created_at DESC, id DESC);

CREATE TABLE ledger_payout_items (
    id                uuid          PRIMARY KEY,
    market_id         uuid          NOT NULL REFERENCES markets (id),
    batch_id          uuid          NOT NULL,
    reference         varchar(16)   NOT NULL,
    provider_id       uuid          NOT NULL,
    payout_method_id  uuid          NOT NULL,
    status            text          NOT NULL CHECK (status IN ('PENDING', 'SENT', 'PAID', 'FAILED', 'CANCELLED')),
    currency          char(3)       NOT NULL REFERENCES currencies (code),
    earnings_amount   numeric(19,4) NOT NULL CHECK (earnings_amount >= 0),
    tips_amount       numeric(19,4) NOT NULL CHECK (tips_amount >= 0),
    amount            numeric(19,4) NOT NULL CHECK (amount > 0),
    channel_reference varchar(100),
    failure_code      text CHECK (failure_code IN ('DESTINATION_INVALID', 'REJECTED', 'OTHER')),
    sent_at           timestamptz,
    paid_at           timestamptz,
    failed_at         timestamptz,
    status_changed_at timestamptz   NOT NULL,
    version           bigint        NOT NULL,
    created_at        timestamptz   NOT NULL,
    updated_at        timestamptz   NOT NULL,
    CONSTRAINT ledger_payout_items_reference UNIQUE (market_id, reference),
    CONSTRAINT ledger_payout_items_market UNIQUE (id, market_id),
    CONSTRAINT ledger_payout_items_one_per_provider UNIQUE (batch_id, provider_id),
    CONSTRAINT ledger_payout_items_batch FOREIGN KEY (batch_id, market_id)
        REFERENCES ledger_payout_batches (id, market_id),
    CONSTRAINT ledger_payout_items_method FOREIGN KEY (payout_method_id, market_id)
        REFERENCES ledger_payout_methods (id, market_id),
    CONSTRAINT ledger_payout_items_amount CHECK (amount = earnings_amount + tips_amount),
    CONSTRAINT ledger_payout_items_paid CHECK ((status = 'PAID') = (paid_at IS NOT NULL)),
    CONSTRAINT ledger_payout_items_failed CHECK ((status = 'FAILED') = (failed_at IS NOT NULL AND failure_code IS NOT NULL))
);

CREATE INDEX ledger_payout_items_batch_idx ON ledger_payout_items (batch_id, id);

CREATE INDEX ledger_payout_items_provider_idx ON ledger_payout_items (market_id, provider_id, created_at DESC, id DESC);

CREATE TABLE ledger_payout_item_earnings (
    item_id     uuid          NOT NULL,
    earning_id  uuid          NOT NULL,
    market_id   uuid          NOT NULL REFERENCES markets (id),
    net_amount  numeric(19,4) NOT NULL CHECK (net_amount > 0),
    released_at timestamptz,
    PRIMARY KEY (item_id, earning_id),
    CONSTRAINT ledger_payout_item_earnings_item FOREIGN KEY (item_id, market_id)
        REFERENCES ledger_payout_items (id, market_id),
    CONSTRAINT ledger_payout_item_earnings_earning FOREIGN KEY (earning_id, market_id)
        REFERENCES ledger_earnings (id, market_id)
);

-- An earning is in at most one PENDING, SENT or PAID item.
CREATE UNIQUE INDEX ledger_payout_item_earnings_once ON ledger_payout_item_earnings (earning_id)
    WHERE released_at IS NULL;

CREATE TABLE ledger_payout_item_tips (
    item_id            uuid          NOT NULL,
    tip_transaction_id uuid          NOT NULL,
    tip_share_id       uuid          NOT NULL,
    market_id          uuid          NOT NULL REFERENCES markets (id),
    amount             numeric(19,4) NOT NULL CHECK (amount > 0),
    released_at        timestamptz,
    PRIMARY KEY (item_id, tip_transaction_id),
    CONSTRAINT ledger_payout_item_tips_item FOREIGN KEY (item_id, market_id)
        REFERENCES ledger_payout_items (id, market_id),
    CONSTRAINT ledger_payout_item_tips_transaction FOREIGN KEY (tip_transaction_id, market_id)
        REFERENCES ledger_transactions (id, market_id)
);

-- A tip share is in at most one PENDING, SENT or PAID item (ledger.yaml CREATING A BATCH: two makers
-- cannot both take it; the second is refused).
CREATE UNIQUE INDEX ledger_payout_item_tips_once ON ledger_payout_item_tips (tip_transaction_id)
    WHERE released_at IS NULL;

CREATE TABLE ledger_idempotency_keys (
    market_id       uuid        NOT NULL REFERENCES markets (id),
    caller_id       uuid        NOT NULL,
    operation       text        NOT NULL,
    idempotency_key text        NOT NULL CHECK (idempotency_key ~ '^[A-Za-z0-9-]{16,64}$'),
    record_id       uuid        NOT NULL,
    created_at      timestamptz NOT NULL,
    PRIMARY KEY (market_id, caller_id, operation, idempotency_key)
);
