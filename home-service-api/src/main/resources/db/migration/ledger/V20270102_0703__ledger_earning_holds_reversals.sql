-- Provider earnings (P1.F1; ledger.yaml, EARNING STATES, HOLDS, REVERSAL, PAY STATEMENTS): what an
-- earning is for and how it was calculated, its holds, and its reversal requests (maker-checker).
--
-- ledger_earnings gains
--   occurrence_id, assignment_id  the visit and the provider's assignment, when the earning is for one
--   pay_lines                     the pay rules' lines (PayResult), as a JSON array of
--                                 {ruleId, type, amount, paidMinutes}; amounts are decimal strings at
--                                 the currency's exponent and add up to gross_amount. NULL for an
--                                 earning recorded without them.
--   status_changed_at             when the status last changed (NULL on rows recorded before this
--                                 migration: read as updated_at)
-- A hold placed or released and a reversal requested or decided change no column of the earning but
-- its version (ledger.yaml: lockVersion rises with every change), so the earning guard now also
-- allows an update that keeps the status and raises the version by one, with no ledger transaction.
--
-- Tables
--   ledger_earning_holds      what stops an earning from moving on: one STAFF hold at a time (placed
--                             and released by staff, with a reason) and RECORD holds named by another
--                             module's record (a guarantee claim, a check-in awaiting verification).
--                             A hold is released by setting released_at; rows are kept.
--   ledger_earning_reversals  a staff member's request to reverse an earning and a second staff
--                             member's decision (PENDING_APPROVAL, APPROVED, REJECTED). The checker is
--                             never the maker. One request waits per earning at a time.
-- The free text (a hold's reason and release note, a reversal's reason and decision note) stays on
-- these rows: the audit log and the status history record IDs and codes only.
--
-- Release timers. From P1.F1 on, recording an earning schedules its release timer (shared_timer,
-- action ledger.earning.release). Earnings recorded before this migration have none, and this
-- migration adds none: there is no such data yet (no earning is recorded outside tests before
-- P1.F1). Releasing a hold on one before its available_at schedules it then.

ALTER TABLE ledger_earnings
    ADD COLUMN occurrence_id     uuid,
    ADD COLUMN assignment_id     uuid,
    ADD COLUMN pay_lines         jsonb CHECK (pay_lines IS NULL OR jsonb_typeof(pay_lines) = 'array'),
    ADD COLUMN status_changed_at timestamptz;

CREATE INDEX ledger_earnings_occurrence_idx ON ledger_earnings (market_id, occurrence_id)
    WHERE occurrence_id IS NOT NULL;

CREATE INDEX ledger_earnings_work_completed_idx ON ledger_earnings (market_id, work_completed_at DESC, id DESC);

-- Replaces P0.27's guard: the same rules, the new columns immutable too, and a version-only change
-- (the status kept, the version raised by one) allowed for holds and reversal requests.
CREATE OR REPLACE FUNCTION ledger_earnings_guard_change() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'ledger_earnings rows cannot be deleted: reverse the earning instead'
            USING ERRCODE = 'restrict_violation';
    END IF;
    IF (NEW.id, NEW.market_id, NEW.source_key, NEW.provider_id, NEW.reference_type, NEW.reference_id,
        NEW.pay_rule_version, NEW.currency, NEW.gross_amount, NEW.withheld_amount, NEW.net_amount,
        NEW.work_completed_at, NEW.available_at, NEW.created_at, NEW.occurrence_id, NEW.assignment_id,
        NEW.pay_lines)
       IS DISTINCT FROM
       (OLD.id, OLD.market_id, OLD.source_key, OLD.provider_id, OLD.reference_type, OLD.reference_id,
        OLD.pay_rule_version, OLD.currency, OLD.gross_amount, OLD.withheld_amount, OLD.net_amount,
        OLD.work_completed_at, OLD.available_at, OLD.created_at, OLD.occurrence_id, OLD.assignment_id,
        OLD.pay_lines) THEN
        RAISE EXCEPTION 'ledger_earnings: only the status of an earning can change'
            USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.status IN ('PAID', 'REVERSED') THEN
        RAISE EXCEPTION 'ledger_earnings: an earning in status % cannot change', OLD.status
            USING ERRCODE = 'restrict_violation';
    END IF;
    IF NEW.status <> OLD.status AND (OLD.status, NEW.status) NOT IN (
            ('PENDING', 'AVAILABLE'), ('AVAILABLE', 'IN_PAYOUT'), ('IN_PAYOUT', 'AVAILABLE'),
            ('IN_PAYOUT', 'PAID'), ('PENDING', 'REVERSED'), ('AVAILABLE', 'REVERSED')) THEN
        RAISE EXCEPTION 'ledger_earnings: an earning cannot move from % to %', OLD.status, NEW.status
            USING ERRCODE = 'restrict_violation';
    END IF;
    IF NEW.version <> OLD.version + 1 THEN
        RAISE EXCEPTION 'ledger_earnings: a status change must raise the version by one (% to %)',
            OLD.version, NEW.version
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

-- Replaces P0.27's check at commit: unchanged, except that a change keeping the status (a hold or a
-- reversal request) has no ledger transaction.
CREATE OR REPLACE FUNCTION ledger_earnings_require_posting() RETURNS trigger
    LANGUAGE plpgsql
AS $$
DECLARE
    expected_rule text;
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NOT EXISTS (SELECT 1 FROM ledger_transactions
                       WHERE earning_id = NEW.id AND market_id = NEW.market_id
                         AND posting_rule = 'earning-accrued'
                         AND source_key = 'earning-accrued:ledger.earning:' || NEW.id::text
                         AND created_txid = pg_current_xact_id()) THEN
            RAISE EXCEPTION 'earning % was recorded without its accrual in the ledger', NEW.id
                USING ERRCODE = 'check_violation';
        END IF;
        RETURN NULL;
    END IF;
    IF NEW.status = OLD.status THEN
        RETURN NULL;
    END IF;
    expected_rule := CASE
        WHEN OLD.status = 'PENDING' AND NEW.status = 'AVAILABLE' THEN 'earning-released'
        WHEN OLD.status = 'AVAILABLE' AND NEW.status = 'IN_PAYOUT' THEN 'earning-added-to-payout'
        WHEN OLD.status = 'IN_PAYOUT' AND NEW.status = 'AVAILABLE' THEN 'earning-payout-failed'
        WHEN OLD.status = 'IN_PAYOUT' AND NEW.status = 'PAID' THEN 'earning-paid'
        WHEN NEW.status = 'REVERSED' THEN 'earning-reversed'
    END;
    IF expected_rule IS NULL OR NOT EXISTS (
            SELECT 1 FROM ledger_transactions
            WHERE earning_id = NEW.id AND market_id = NEW.market_id
              AND posting_rule = expected_rule
              AND source_key = expected_rule || ':ledger.earning:' || NEW.id::text || ':' || NEW.version::text
              AND created_txid = pg_current_xact_id()) THEN
        RAISE EXCEPTION 'earning % changed to % without its ledger transaction', NEW.id, NEW.status
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END;
$$;

CREATE TABLE ledger_earning_holds (
    id             uuid        PRIMARY KEY,
    market_id      uuid        NOT NULL REFERENCES markets (id),
    earning_id     uuid        NOT NULL,
    kind           text        NOT NULL CHECK (kind IN ('STAFF', 'RECORD')),
    -- RECORD: the record that holds it, for example support.guarantee-claim and the claim's ID.
    reference_type text,
    reference_id   uuid,
    -- STAFF: the reason and the staff user who placed it.
    reason         text,
    placed_by      uuid,
    placed_at      timestamptz NOT NULL,
    released_at    timestamptz,
    released_by    text,
    release_note   text,
    version        bigint      NOT NULL,
    created_at     timestamptz NOT NULL,
    updated_at     timestamptz NOT NULL,
    CONSTRAINT ledger_earning_holds_earning FOREIGN KEY (earning_id, market_id)
        REFERENCES ledger_earnings (id, market_id),
    CONSTRAINT ledger_earning_holds_record CHECK (
        (kind = 'RECORD') = (reference_type IS NOT NULL AND reference_id IS NOT NULL)),
    CONSTRAINT ledger_earning_holds_staff CHECK (
        (kind = 'STAFF') = (reason IS NOT NULL AND placed_by IS NOT NULL)),
    CONSTRAINT ledger_earning_holds_released CHECK ((released_at IS NULL) = (released_by IS NULL))
);

-- One open STAFF hold per earning, and one open hold per earning and holding record.
CREATE UNIQUE INDEX ledger_earning_holds_one_staff ON ledger_earning_holds (earning_id)
    WHERE kind = 'STAFF' AND released_at IS NULL;

CREATE UNIQUE INDEX ledger_earning_holds_one_per_record ON ledger_earning_holds (earning_id, reference_type, reference_id)
    WHERE kind = 'RECORD' AND released_at IS NULL;

CREATE INDEX ledger_earning_holds_open_idx ON ledger_earning_holds (earning_id) WHERE released_at IS NULL;

CREATE INDEX ledger_earning_holds_reference_idx ON ledger_earning_holds (market_id, reference_type, reference_id)
    WHERE released_at IS NULL;

CREATE TABLE ledger_earning_reversals (
    id           uuid        PRIMARY KEY,
    market_id    uuid        NOT NULL REFERENCES markets (id),
    earning_id   uuid        NOT NULL,
    status       text        NOT NULL CHECK (status IN ('PENDING_APPROVAL', 'APPROVED', 'REJECTED')),
    reason       text        NOT NULL,
    requested_by uuid        NOT NULL,
    requested_at timestamptz NOT NULL,
    decided_by   uuid,
    decided_at   timestamptz,
    note         text,
    version      bigint      NOT NULL,
    created_at   timestamptz NOT NULL,
    updated_at   timestamptz NOT NULL,
    CONSTRAINT ledger_earning_reversals_earning FOREIGN KEY (earning_id, market_id)
        REFERENCES ledger_earnings (id, market_id),
    -- Maker-checker (Design §9.2): the checker is never the maker.
    CONSTRAINT ledger_earning_reversals_checker_not_maker CHECK (decided_by IS DISTINCT FROM requested_by),
    CONSTRAINT ledger_earning_reversals_decided CHECK (
        (status = 'PENDING_APPROVAL') = (decided_by IS NULL AND decided_at IS NULL))
);

CREATE UNIQUE INDEX ledger_earning_reversals_one_waiting ON ledger_earning_reversals (earning_id)
    WHERE status = 'PENDING_APPROVAL';

CREATE INDEX ledger_earning_reversals_earning_idx ON ledger_earning_reversals (earning_id, requested_at DESC);
