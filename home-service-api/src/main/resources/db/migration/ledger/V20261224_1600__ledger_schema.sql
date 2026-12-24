-- Ledger (Design §10.8, §15.5): a double-entry ledger, provider earnings and their states.
-- Written only through the ledger module's LedgerService and EarningsService.
--
-- Tables
--   ledger_accounts      the chart of accounts, instantiated per market and currency (and per
--                        provider for provider accounts). Created on first use.
--   ledger_transactions  one row per posting: a balanced set of entries for one business event,
--                        identified by its source key (idempotency).
--   ledger_entries       the debit and credit lines of a transaction. Amounts are positive; the
--                        side says which way they count.
--   ledger_earnings      provider earnings and their state (pending, available, in payout, paid,
--                        reversed). Every state change posts a transaction that moves the money
--                        between the provider's payable accounts, so balances are always the sum
--                        of entries.
--
-- Integrity rules enforced here as well as in the application:
--   * Every transaction balances: per transaction and currency, debits equal credits, and it has
--     at least two entries. Deferred constraint triggers check this at commit, so a transaction
--     that does not balance fails as a whole.
--   * A transaction is closed once its database transaction ends: entries can only be added by
--     the database transaction that created it (created_txid, the top-level transaction ID, also
--     inside savepoints). So balanced lines cannot be appended to an old transaction later.
--   * A transaction has one currency: entries reference (transaction, market, currency) and
--     (account, market, currency), so an entry in another currency or market is rejected. A
--     transaction of an earning is in the earning's currency, and a reversal in the currency of
--     the transaction it reverses.
--   * A reversal reverses an ordinary transaction: never another reversal, never an earning's
--     transaction (an earning is reversed through its own state machine).
--   * Stored amounts are aligned to their currency's exponent (no ETB 10.005, no UGX 0.5), on
--     entries and earnings. Note that a numeric(19,4) column rounds an input with more than four
--     decimal places before any check sees it (ETB 10.00001 is stored as 10.0000), so the
--     application's Money.requireAligned is the primary guard; the database checks the stored
--     value.
--   * Accounts, transactions and entries are append-only: UPDATE, DELETE and TRUNCATE are
--     rejected for every role, including the table owner. Corrections are reversing
--     transactions. Deployments should also grant the application role only SELECT and INSERT on
--     these tables (follow-up for the deployment task).
--   * Earnings can change only their status, version and updated_at, only along the earning
--     transition table (EarningTransitions), with the version raised by exactly one, and are never
--     deleted. Recording an earning and every status change must post its ledger transaction in
--     the same database transaction (deferred checks).
--
-- Like the administration module's append-only tables, a future retention or backfill job that
-- must change rows has to run as the table owner with ALTER TABLE ... DISABLE TRIGGER inside its
-- own reviewed migration. Flyway clean (tests and local resets only) drops the tables.
-- A data-only pg_restore or bulk backfill of these tables needs --disable-triggers (as a superuser):
-- the checks below refuse entries outside the database transaction that created their ledger
-- transaction, and earning rows without a posting from the same database transaction.
--
-- Amounts are numeric(19,4), like every money column, with one currency column per row because
-- all amounts of a row share it.

CREATE FUNCTION ledger_reject_change() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION '% is append-only: % is not allowed', TG_TABLE_NAME, TG_OP
        USING ERRCODE = 'restrict_violation';
END;
$$;

-- The chart of accounts (LedgerAccountType). Provider accounts have a holder (the provider's ID);
-- platform accounts have none. NULLS NOT DISTINCT makes each platform account unique too.
CREATE TABLE ledger_accounts (
    id           uuid        PRIMARY KEY,
    market_id    uuid        NOT NULL REFERENCES markets (id),
    account_type text        NOT NULL CHECK (account_type IN (
                     'CUSTOMER_RECEIPTS', 'PLATFORM_REVENUE', 'PROVIDER_PAYABLES_PENDING',
                     'PROVIDER_PAYABLES_AVAILABLE', 'PROVIDER_PAYABLES_IN_PAYOUT', 'TIPS_PAYABLE',
                     'REFUNDS', 'GATEWAY_FEES', 'TAXES_WITHHELD')),
    holder_id    uuid,
    currency     char(3)     NOT NULL REFERENCES currencies (code),
    created_at   timestamptz NOT NULL,
    CONSTRAINT ledger_accounts_identity UNIQUE NULLS NOT DISTINCT (market_id, account_type, holder_id, currency),
    -- Target of the entries' foreign key: an entry's account is in the entry's market and currency.
    CONSTRAINT ledger_accounts_market_currency UNIQUE (id, market_id, currency),
    CONSTRAINT ledger_accounts_holder_matches_type CHECK (
        (account_type IN ('PROVIDER_PAYABLES_PENDING', 'PROVIDER_PAYABLES_AVAILABLE',
                          'PROVIDER_PAYABLES_IN_PAYOUT', 'TIPS_PAYABLE')) = (holder_id IS NOT NULL))
);

CREATE TABLE ledger_earnings (
    id                uuid          PRIMARY KEY,
    market_id         uuid          NOT NULL REFERENCES markets (id),
    -- The business event that produced the earning, for idempotency, for example
    -- scheduling.occurrence:<id>:<provider id>. Recording it twice returns the first earning.
    source_key        text          NOT NULL,
    provider_id       uuid          NOT NULL,
    -- The record the earning is for: an order, visit, placement or payment (Design §10.8).
    reference_type    text          NOT NULL,
    reference_id      uuid          NOT NULL,
    -- The pay-rule version the earning was calculated with (Design §10.8, P0.24).
    pay_rule_version  text,
    status            text          NOT NULL
        CHECK (status IN ('PENDING', 'AVAILABLE', 'IN_PAYOUT', 'PAID', 'REVERSED')),
    currency          char(3)       NOT NULL REFERENCES currencies (code),
    gross_amount      numeric(19,4) NOT NULL CHECK (gross_amount > 0),
    withheld_amount   numeric(19,4) NOT NULL CHECK (withheld_amount >= 0),
    net_amount        numeric(19,4) NOT NULL CHECK (net_amount > 0),
    work_completed_at timestamptz   NOT NULL,
    -- When the hold (dispute window) ends and the earning may become available.
    available_at      timestamptz   NOT NULL,
    version           bigint        NOT NULL,
    created_at        timestamptz   NOT NULL,
    updated_at        timestamptz   NOT NULL,
    CONSTRAINT ledger_earnings_source UNIQUE (market_id, source_key),
    CONSTRAINT ledger_earnings_market UNIQUE (id, market_id),
    CONSTRAINT ledger_earnings_net_is_gross_minus_withheld CHECK (net_amount = gross_amount - withheld_amount)
);

CREATE INDEX ledger_earnings_provider_idx ON ledger_earnings (market_id, provider_id, status);

CREATE TABLE ledger_transactions (
    id                      uuid        PRIMARY KEY,
    market_id               uuid        NOT NULL REFERENCES markets (id),
    -- The business event, for idempotency: posting the same source key twice creates one
    -- transaction. Format <posting rule>:<reference type>:<reference id>[:<n>].
    source_key              text        NOT NULL,
    -- The posting rule that built it (PostingRules), for example payment-received.
    posting_rule            text        NOT NULL,
    reference_type          text        NOT NULL,
    reference_id            uuid        NOT NULL,
    currency                char(3)     NOT NULL REFERENCES currencies (code),
    -- Set when the transaction belongs to an earning's lifecycle.
    earning_id              uuid,
    -- Set on a reversing transaction: the transaction it cancels. A transaction is reversed at
    -- most once.
    reverses_transaction_id uuid,
    actor_type              text        NOT NULL
        CHECK (actor_type IN ('CUSTOMER', 'PROVIDER', 'STAFF', 'SYSTEM', 'GATEWAY')),
    actor_id                text        NOT NULL,
    reason                  text,
    correlation_id          text,
    posted_at               timestamptz NOT NULL,
    -- The top-level database transaction that created the row (set by a trigger, whatever the
    -- insert says). Entries are only accepted from that database transaction.
    created_txid            xid8        NOT NULL DEFAULT pg_current_xact_id(),
    CONSTRAINT ledger_transactions_source UNIQUE (market_id, source_key),
    CONSTRAINT ledger_transactions_market UNIQUE (id, market_id),
    -- Target of the entries' foreign key: an entry is in its transaction's market and currency.
    CONSTRAINT ledger_transactions_market_currency UNIQUE (id, market_id, currency),
    CONSTRAINT ledger_transactions_reversed_once UNIQUE (reverses_transaction_id),
    CONSTRAINT ledger_transactions_earning FOREIGN KEY (earning_id, market_id)
        REFERENCES ledger_earnings (id, market_id),
    CONSTRAINT ledger_transactions_reverses FOREIGN KEY (reverses_transaction_id, market_id)
        REFERENCES ledger_transactions (id, market_id)
);

CREATE INDEX ledger_transactions_earning_idx ON ledger_transactions (earning_id);

CREATE TABLE ledger_entries (
    id             uuid          PRIMARY KEY,
    market_id      uuid          NOT NULL REFERENCES markets (id),
    transaction_id uuid          NOT NULL,
    line_no        integer       NOT NULL CHECK (line_no > 0),
    account_id     uuid          NOT NULL,
    side           text          NOT NULL CHECK (side IN ('DEBIT', 'CREDIT')),
    amount         numeric(19,4) NOT NULL CHECK (amount > 0),
    currency       char(3)       NOT NULL,
    CONSTRAINT ledger_entries_line UNIQUE (transaction_id, line_no),
    CONSTRAINT ledger_entries_transaction FOREIGN KEY (transaction_id, market_id, currency)
        REFERENCES ledger_transactions (id, market_id, currency),
    CONSTRAINT ledger_entries_account FOREIGN KEY (account_id, market_id, currency)
        REFERENCES ledger_accounts (id, market_id, currency)
);

CREATE INDEX ledger_entries_account_idx ON ledger_entries (account_id);

-- Balance check for one transaction: at least two entries, debits equal credits per currency, and
-- every amount aligned to its currency's exponent.
CREATE FUNCTION ledger_check_transaction(checked_id uuid) RETURNS void
    LANGUAGE plpgsql
AS $$
DECLARE
    line_count bigint;
    unbalanced text;
    unaligned  bigint;
BEGIN
    SELECT count(*) INTO line_count FROM ledger_entries WHERE transaction_id = checked_id;
    IF line_count < 2 THEN
        RAISE EXCEPTION 'ledger transaction % has % entries; a posting needs at least two', checked_id, line_count
            USING ERRCODE = 'check_violation';
    END IF;

    SELECT string_agg(per_currency.currency || ' ' || per_currency.total::text, ', ') INTO unbalanced
    FROM (SELECT e.currency AS currency,
                 sum(CASE e.side WHEN 'DEBIT' THEN e.amount ELSE -e.amount END) AS total
          FROM ledger_entries e
          WHERE e.transaction_id = checked_id
          GROUP BY e.currency) AS per_currency
    WHERE per_currency.total <> 0;
    IF unbalanced IS NOT NULL THEN
        RAISE EXCEPTION 'ledger transaction % does not balance: debits minus credits is %', checked_id, unbalanced
            USING ERRCODE = 'check_violation';
    END IF;

    SELECT count(*) INTO unaligned
    FROM ledger_entries e
    JOIN currencies c ON c.code = e.currency
    WHERE e.transaction_id = checked_id AND e.amount <> round(e.amount, c.exponent);
    IF unaligned > 0 THEN
        RAISE EXCEPTION 'ledger transaction % has % entries with more decimal places than their currency allows',
            checked_id, unaligned
            USING ERRCODE = 'check_violation';
    END IF;
END;
$$;

CREATE FUNCTION ledger_check_new_transaction() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    PERFORM ledger_check_transaction(NEW.id);
    RETURN NULL;
END;
$$;

CREATE FUNCTION ledger_check_new_entry() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    PERFORM ledger_check_transaction(NEW.transaction_id);
    RETURN NULL;
END;
$$;

-- A new transaction: stamped with the current database transaction, in its earning's currency, and
-- reversing only an ordinary transaction in the same currency.
CREATE FUNCTION ledger_transactions_check_insert() RETURNS trigger
    LANGUAGE plpgsql
AS $$
DECLARE
    earning_currency  char(3);
    reversed_currency char(3);
    reversed_earning  uuid;
    reversed_reverses uuid;
BEGIN
    NEW.created_txid := pg_current_xact_id();
    IF NEW.earning_id IS NOT NULL THEN
        SELECT currency INTO earning_currency FROM ledger_earnings WHERE id = NEW.earning_id;
        IF earning_currency IS DISTINCT FROM NEW.currency THEN
            RAISE EXCEPTION 'ledger transaction % is not in its earning''s currency', NEW.id
                USING ERRCODE = 'check_violation';
        END IF;
    END IF;
    IF NEW.reverses_transaction_id IS NOT NULL THEN
        SELECT currency, earning_id, reverses_transaction_id
          INTO reversed_currency, reversed_earning, reversed_reverses
          FROM ledger_transactions WHERE id = NEW.reverses_transaction_id;
        IF reversed_reverses IS NOT NULL THEN
            RAISE EXCEPTION 'ledger transaction % would reverse a reversal', NEW.id
                USING ERRCODE = 'check_violation';
        END IF;
        IF reversed_earning IS NOT NULL THEN
            RAISE EXCEPTION 'ledger transaction % would reverse a transaction of an earning; reverse the earning',
                NEW.id
                USING ERRCODE = 'check_violation';
        END IF;
        IF reversed_currency IS DISTINCT FROM NEW.currency THEN
            RAISE EXCEPTION 'ledger transaction % is not in the currency of the transaction it reverses', NEW.id
                USING ERRCODE = 'check_violation';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER ledger_transactions_checked_insert
    BEFORE INSERT ON ledger_transactions
    FOR EACH ROW EXECUTE FUNCTION ledger_transactions_check_insert();

-- Entries can only be added by the database transaction that created their ledger transaction.
-- SQLSTATE 23001 (restrict_violation) with this message.
CREATE FUNCTION ledger_entries_require_open_transaction() RETURNS trigger
    LANGUAGE plpgsql
AS $$
DECLARE
    parent_txid xid8;
BEGIN
    SELECT created_txid INTO parent_txid FROM ledger_transactions WHERE id = NEW.transaction_id;
    IF parent_txid IS NOT NULL AND parent_txid <> pg_current_xact_id() THEN
        RAISE EXCEPTION 'ledger transaction % is closed: entries can only be added when it is posted',
            NEW.transaction_id
            USING ERRCODE = 'restrict_violation';
    END IF;
    -- A missing parent is left to the foreign key.
    RETURN NEW;
END;
$$;

CREATE TRIGGER ledger_entries_open_transaction_only
    BEFORE INSERT ON ledger_entries
    FOR EACH ROW EXECUTE FUNCTION ledger_entries_require_open_transaction();

-- Deferred to commit, when every entry of the transaction has been inserted. The check on the
-- transaction row also catches a transaction without any entries.
CREATE CONSTRAINT TRIGGER ledger_transactions_balanced
    AFTER INSERT ON ledger_transactions
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION ledger_check_new_transaction();

CREATE CONSTRAINT TRIGGER ledger_entries_balanced
    AFTER INSERT ON ledger_entries
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION ledger_check_new_entry();

CREATE TRIGGER ledger_accounts_append_only
    BEFORE UPDATE OR DELETE ON ledger_accounts
    FOR EACH ROW EXECUTE FUNCTION ledger_reject_change();

CREATE TRIGGER ledger_accounts_no_truncate
    BEFORE TRUNCATE ON ledger_accounts
    FOR EACH STATEMENT EXECUTE FUNCTION ledger_reject_change();

CREATE TRIGGER ledger_transactions_append_only
    BEFORE UPDATE OR DELETE ON ledger_transactions
    FOR EACH ROW EXECUTE FUNCTION ledger_reject_change();

CREATE TRIGGER ledger_transactions_no_truncate
    BEFORE TRUNCATE ON ledger_transactions
    FOR EACH STATEMENT EXECUTE FUNCTION ledger_reject_change();

CREATE TRIGGER ledger_entries_append_only
    BEFORE UPDATE OR DELETE ON ledger_entries
    FOR EACH ROW EXECUTE FUNCTION ledger_reject_change();

CREATE TRIGGER ledger_entries_no_truncate
    BEFORE TRUNCATE ON ledger_entries
    FOR EACH STATEMENT EXECUTE FUNCTION ledger_reject_change();

-- Earnings: amounts aligned to the currency on insert.
CREATE FUNCTION ledger_earnings_check_insert() RETURNS trigger
    LANGUAGE plpgsql
AS $$
DECLARE
    currency_exponent integer;
BEGIN
    SELECT exponent INTO currency_exponent FROM currencies WHERE code = NEW.currency;
    IF NEW.gross_amount <> round(NEW.gross_amount, currency_exponent)
       OR NEW.withheld_amount <> round(NEW.withheld_amount, currency_exponent)
       OR NEW.net_amount <> round(NEW.net_amount, currency_exponent) THEN
        RAISE EXCEPTION 'earning % has amounts with more decimal places than its currency allows', NEW.id
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER ledger_earnings_checked_insert
    BEFORE INSERT ON ledger_earnings
    FOR EACH ROW EXECUTE FUNCTION ledger_earnings_check_insert();

-- Earnings: only the status moves (with version and updated_at), only along the transition table,
-- and the version rises by exactly one per change. Keep the pairs in step with EarningTransitions.
CREATE FUNCTION ledger_earnings_guard_change() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'ledger_earnings rows cannot be deleted: reverse the earning instead'
            USING ERRCODE = 'restrict_violation';
    END IF;
    IF (NEW.id, NEW.market_id, NEW.source_key, NEW.provider_id, NEW.reference_type, NEW.reference_id,
        NEW.pay_rule_version, NEW.currency, NEW.gross_amount, NEW.withheld_amount, NEW.net_amount,
        NEW.work_completed_at, NEW.available_at, NEW.created_at)
       IS DISTINCT FROM
       (OLD.id, OLD.market_id, OLD.source_key, OLD.provider_id, OLD.reference_type, OLD.reference_id,
        OLD.pay_rule_version, OLD.currency, OLD.gross_amount, OLD.withheld_amount, OLD.net_amount,
        OLD.work_completed_at, OLD.available_at, OLD.created_at) THEN
        RAISE EXCEPTION 'ledger_earnings: only the status of an earning can change'
            USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.status IN ('PAID', 'REVERSED') THEN
        RAISE EXCEPTION 'ledger_earnings: an earning in status % cannot change', OLD.status
            USING ERRCODE = 'restrict_violation';
    END IF;
    IF (OLD.status, NEW.status) NOT IN (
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

CREATE TRIGGER ledger_earnings_guarded
    BEFORE UPDATE OR DELETE ON ledger_earnings
    FOR EACH ROW EXECUTE FUNCTION ledger_earnings_guard_change();

-- At commit: a new earning has its accrual, and each status change the ledger transaction of its
-- posting rule (source key <rule>:ledger.earning:<id>:<new version>, see PostingRules), both posted
-- by this same database transaction, so the earning's state and its money move together. A
-- matching transaction committed earlier (for example a pre-inserted key) does not count.
CREATE FUNCTION ledger_earnings_require_posting() RETURNS trigger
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

CREATE CONSTRAINT TRIGGER ledger_earnings_posted
    AFTER INSERT OR UPDATE ON ledger_earnings
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION ledger_earnings_require_posting();

CREATE TRIGGER ledger_earnings_no_truncate
    BEFORE TRUNCATE ON ledger_earnings
    FOR EACH STATEMENT EXECUTE FUNCTION ledger_reject_change();
