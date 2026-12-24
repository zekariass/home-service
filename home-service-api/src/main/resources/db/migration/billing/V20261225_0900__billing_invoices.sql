-- Billing schedules, invoices, credit notes, payment allocations and document numbering
-- (Plan P0.26; Design §4.3, §6.3, §8.5, §10.11, §15.5, §15.7).
--
-- Every table is market-scoped: market_id plus the BaseEntity columns (id, version, created_at,
-- updated_at). Rows that belong to an invoice belong to the invoice's market: the composite foreign
-- keys enforce it (P0.13's pattern). Agreements, occurrences, price snapshots and payments are other
-- modules' records: they are referenced by ID only, never by a foreign key into another module's
-- tables (AGENTS.md section 6), so each module keeps its own data.
--
-- Money is <name>_amount numeric(19,4) plus <name>_currency char(3), and every amount of one row is
-- in the row's one currency (CHECKs below). Money.requireAligned in the application is the primary
-- guard against amounts finer than the currency allows; a numeric(19,4) column only guards its own
-- four decimal places.
--
-- Status columns hold the state of the invoice transition table (InvoiceLifecycle); every change
-- goes through it and is recorded in status_history, so no CHECK here repeats which transitions
-- are allowed.
--
-- Immutability (Design §10.11: "corrections are made with credit notes against an issued invoice,
-- never by editing it"), enforced here as well as in the code:
--   * An invoice is a draft until it is issued. Issuing gives it its number, issue time and due
--     dates. From then on the invoice document (parties, period, total, number, dates) never
--     changes: only its status and the running totals of payments allocated and credit notes
--     issued against it, which follow from the append-only rows below.
--   * Invoice lines are written while their invoice is a draft and never changed afterwards.
--   * Credit notes and payment allocations are append-only.
--   * Issued invoices are never deleted. Like the administration and ledger modules' append-only
--     tables, a future retention job that must change rows runs as the table owner with ALTER TABLE
--     ... DISABLE TRIGGER inside its own reviewed migration. Flyway clean (tests and local resets
--     only) drops the tables. Deployments should also grant the application role no DELETE on these
--     tables (follow-up for the deployment task).

CREATE FUNCTION billing_reject_change() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION '% is append-only: % is not allowed', TG_TABLE_NAME, TG_OP
        USING ERRCODE = 'restrict_violation';
END;
$$;

-- Document number series: one counter per market and document type (invoices, credit notes).
-- Receipts and VAT reporting need sequential numbers per market with no gaps (Design §10.11): a
-- number is taken only when a document is issued, inside the issuing transaction, with the series
-- row locked (SELECT ... FOR UPDATE), so a transaction that rolls back gives its number back and
-- concurrent issues wait for each other. Drafts never get a number.
-- The format (prefix plus a zero-padded sequence) is per market, seeded per market below.
-- OPEN-QUESTION (Plan decision D6, https://github.com/zekariass/home-service/pull/39): the numbering
-- format, gap rules, whether series restart each fiscal year and the e-invoicing format are
-- confirmed with a tax advisor. Seeded values are illustrative.
CREATE TABLE billing_number_series (
    id             uuid        PRIMARY KEY,
    market_id      uuid        NOT NULL REFERENCES markets (id),
    series         varchar(20) NOT NULL CHECK (series IN ('INVOICE', 'CREDIT_NOTE')),
    prefix         varchar(16) NOT NULL CHECK (prefix ~ '^[A-Z0-9][A-Z0-9-]*$'),
    minimum_digits integer     NOT NULL CHECK (minimum_digits BETWEEN 1 AND 12),
    -- The sequence the next issued document gets.
    next_number    bigint      NOT NULL CHECK (next_number >= 1),
    version        bigint      NOT NULL,
    created_at     timestamptz NOT NULL,
    updated_at     timestamptz NOT NULL,
    UNIQUE (market_id, series)
);

-- A series never moves back and keeps its identity. The application takes one number at a time;
-- a jump forward stays possible, for a migration that starts a series at a decided number (D6).
CREATE FUNCTION billing_number_series_check_update() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF NEW.id <> OLD.id OR NEW.market_id <> OLD.market_id OR NEW.series <> OLD.series THEN
        RAISE EXCEPTION 'a number series keeps its market and document type'
            USING ERRCODE = 'restrict_violation';
    END IF;
    IF NEW.next_number < OLD.next_number THEN
        RAISE EXCEPTION 'number series % of market % cannot go back from % to %', OLD.series, OLD.market_id,
            OLD.next_number, NEW.next_number
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER billing_number_series_forward_only
    BEFORE UPDATE ON billing_number_series
    FOR EACH ROW EXECUTE FUNCTION billing_number_series_check_update();
CREATE TRIGGER billing_number_series_no_delete
    BEFORE DELETE ON billing_number_series
    FOR EACH ROW EXECUTE FUNCTION billing_reject_change();
CREATE TRIGGER billing_number_series_no_truncate
    BEFORE TRUNCATE ON billing_number_series
    FOR EACH STATEMENT EXECUTE FUNCTION billing_reject_change();

-- The billing schedule of an agreement (Design §4.3): what generates its invoices. One per
-- agreement (scheduling module), opened when the agreement is created.
--   cadence           SINGLE  one invoice (a one-time order)
--                     CYCLE   one invoice per cycle of cycle_days days from anchor_date (a recurring plan)
--                     MONTH   one invoice per calendar month from anchor_date (a placement)
--   anchor_date       the local date period 0 starts on: the first date of the agreement's schedule
--   unit_price        the agreement's agreed price: of one occurrence, or of one month for a placement
--   next_period       the next period to invoice; next_issue_at is when (NULL once the schedule ended)
--   ended_at          when the schedule stopped invoicing: the agreement ended or its schedule has no
--                     more periods
CREATE TABLE billing_schedules (
    id                uuid          PRIMARY KEY,
    market_id         uuid          NOT NULL REFERENCES markets (id),
    agreement_id      uuid          NOT NULL,
    agreement_kind    varchar(20)   NOT NULL
        CHECK (agreement_kind IN ('ONE_TIME_ORDER', 'RECURRING_PLAN', 'PLACEMENT')),
    payer_customer_id uuid          NOT NULL,
    cadence           varchar(10)   NOT NULL CHECK (cadence IN ('SINGLE', 'CYCLE', 'MONTH')),
    cycle_days        integer       CHECK (cycle_days BETWEEN 1 AND 366),
    anchor_date       date          NOT NULL,
    time_zone         text          NOT NULL,
    unit_price_amount   numeric(19,4) NOT NULL CHECK (unit_price_amount >= 0),
    unit_price_currency char(3)       NOT NULL REFERENCES currencies (code),
    next_period       integer       NOT NULL CHECK (next_period >= 0),
    next_issue_at     timestamptz,
    ended_at          timestamptz,
    version           bigint        NOT NULL,
    created_at        timestamptz   NOT NULL,
    updated_at        timestamptz   NOT NULL,
    UNIQUE (market_id, agreement_id),
    UNIQUE (id, market_id),
    CHECK ((cadence = 'CYCLE') = (cycle_days IS NOT NULL)),
    CHECK (ended_at IS NULL OR next_issue_at IS NULL)
);
CREATE INDEX billing_schedules_market_agreement ON billing_schedules (market_id, agreement_id);

-- Invoices (Design §10.11): numbered records of what a customer owes, between agreements and
-- payments. A PERIOD invoice is one period of a billing schedule; an ADDITIONAL invoice is an extra
-- charge on the agreement (overtime, a late-cancellation fee, damage recovery).
--   number/number_sequence  given at issue from the market's INVOICE series (NULL while a draft,
--                           and for a draft discarded as void)
--   issued_at               when it was issued
--   due_at                  when payment is due; overdue_at = due_at plus the grace period
--   paid_amount             the sum of the payment allocations against it
--   credited_amount         the sum of the credit notes against it
CREATE TABLE invoices (
    id                  uuid          PRIMARY KEY,
    market_id           uuid          NOT NULL REFERENCES markets (id),
    agreement_id        uuid          NOT NULL,
    billing_schedule_id uuid,
    period_number       integer       CHECK (period_number >= 0),
    period_starts_on    date,
    period_ends_on      date,
    kind                varchar(20)   NOT NULL CHECK (kind IN ('PERIOD', 'ADDITIONAL')),
    status              varchar(20)   NOT NULL
        CHECK (status IN ('DRAFT', 'ISSUED', 'DUE', 'OVERDUE', 'PARTLY_PAID', 'PAID', 'VOID', 'WRITTEN_OFF')),
    payer_customer_id   uuid          NOT NULL,
    number              varchar(32),
    number_sequence     bigint        CHECK (number_sequence >= 1),
    issued_at           timestamptz,
    due_at              timestamptz,
    overdue_at          timestamptz,
    total_amount        numeric(19,4) NOT NULL CHECK (total_amount >= 0),
    total_currency      char(3)       NOT NULL REFERENCES currencies (code),
    paid_amount         numeric(19,4) NOT NULL CHECK (paid_amount >= 0),
    paid_currency       char(3)       NOT NULL REFERENCES currencies (code),
    credited_amount     numeric(19,4) NOT NULL CHECK (credited_amount >= 0),
    credited_currency   char(3)       NOT NULL REFERENCES currencies (code),
    version             bigint        NOT NULL,
    created_at          timestamptz   NOT NULL,
    updated_at          timestamptz   NOT NULL,
    UNIQUE (id, market_id),
    UNIQUE (market_id, number),
    UNIQUE (market_id, number_sequence),
    -- One invoice per period of a schedule: issuing a period again finds the first one.
    UNIQUE (market_id, billing_schedule_id, period_number),
    FOREIGN KEY (billing_schedule_id, market_id) REFERENCES billing_schedules (id, market_id),
    CHECK (paid_currency = total_currency AND credited_currency = total_currency),
    CHECK ((kind = 'PERIOD') = (billing_schedule_id IS NOT NULL AND period_number IS NOT NULL)),
    CHECK ((number IS NULL) = (number_sequence IS NULL)),
    CHECK ((number IS NULL) = (issued_at IS NULL)),
    CHECK ((issued_at IS NULL) = (due_at IS NULL) AND (due_at IS NULL) = (overdue_at IS NULL)),
    CHECK (due_at IS NULL OR (due_at >= issued_at AND overdue_at >= due_at)),
    -- A draft has no number; every other status but VOID (a discarded draft) has one.
    CHECK (status <> 'DRAFT' OR number IS NULL),
    CHECK (status IN ('DRAFT', 'VOID') OR number IS NOT NULL),
    -- Never more paid and credited than the total: a credit note reduces only what is still owed,
    -- and a payment pays at most that (overpayment and credit against paid money are open
    -- questions 6 and 7). The balance is never negative.
    CHECK (paid_amount + credited_amount <= total_amount)
);
CREATE INDEX invoices_market_agreement ON invoices (market_id, agreement_id, created_at);
CREATE INDEX invoices_market_status ON invoices (market_id, status);

-- Once issued, only the status and the running totals change, and nothing is deleted.
CREATE FUNCTION billing_invoices_check_update() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF OLD.number IS NULL THEN
        -- A draft: issuing fills in the number and dates; nothing else may change but the status.
        IF NEW.number IS NOT NULL THEN
            -- Issuing: only a draft (not a discarded one), charging something, its total the sum of
            -- its lines, all in its currency.
            IF OLD.status <> 'DRAFT' THEN
                RAISE EXCEPTION 'invoice %: only a draft is issued, not one that is %', OLD.id, OLD.status
                    USING ERRCODE = 'restrict_violation';
            END IF;
            IF NEW.total_amount <= 0 THEN
                RAISE EXCEPTION 'invoice %: an invoice charging nothing is not issued', OLD.id
                    USING ERRCODE = 'restrict_violation';
            END IF;
            IF NEW.total_amount IS DISTINCT FROM
                   (SELECT sum(amount) FROM invoice_lines WHERE invoice_id = OLD.id)
               OR EXISTS (SELECT 1 FROM invoice_lines
                          WHERE invoice_id = OLD.id AND amount_currency <> NEW.total_currency) THEN
                RAISE EXCEPTION 'invoice %: its total is not the sum of its lines in its currency', OLD.id
                    USING ERRCODE = 'restrict_violation';
            END IF;
        END IF;
        IF (NEW.id, NEW.market_id, NEW.agreement_id, NEW.billing_schedule_id, NEW.period_number,
                NEW.period_starts_on, NEW.period_ends_on, NEW.kind, NEW.payer_customer_id, NEW.total_amount,
                NEW.total_currency, NEW.paid_amount, NEW.credited_amount)
            IS DISTINCT FROM
           (OLD.id, OLD.market_id, OLD.agreement_id, OLD.billing_schedule_id, OLD.period_number,
                OLD.period_starts_on, OLD.period_ends_on, OLD.kind, OLD.payer_customer_id, OLD.total_amount,
                OLD.total_currency, OLD.paid_amount, OLD.credited_amount) THEN
            RAISE EXCEPTION 'invoice %: a draft''s lines and parties are fixed when it is created', OLD.id
                USING ERRCODE = 'restrict_violation';
        END IF;
        RETURN NEW;
    END IF;
    IF (NEW.id, NEW.market_id, NEW.agreement_id, NEW.billing_schedule_id, NEW.period_number,
            NEW.period_starts_on, NEW.period_ends_on, NEW.kind, NEW.payer_customer_id, NEW.number,
            NEW.number_sequence, NEW.issued_at, NEW.due_at, NEW.overdue_at, NEW.total_amount, NEW.total_currency,
            NEW.created_at)
        IS DISTINCT FROM
       (OLD.id, OLD.market_id, OLD.agreement_id, OLD.billing_schedule_id, OLD.period_number,
            OLD.period_starts_on, OLD.period_ends_on, OLD.kind, OLD.payer_customer_id, OLD.number,
            OLD.number_sequence, OLD.issued_at, OLD.due_at, OLD.overdue_at, OLD.total_amount, OLD.total_currency,
            OLD.created_at) THEN
        RAISE EXCEPTION 'invoice % is issued: it is never edited; issue a credit note instead', OLD.number
            USING ERRCODE = 'restrict_violation';
    END IF;
    IF NEW.paid_amount < OLD.paid_amount OR NEW.credited_amount < OLD.credited_amount THEN
        RAISE EXCEPTION 'invoice %: payments and credit notes are never taken back from an invoice', OLD.number
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE FUNCTION billing_invoices_check_delete() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF OLD.number IS NOT NULL THEN
        RAISE EXCEPTION 'invoice % is issued: it is never deleted', OLD.number
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN OLD;
END;
$$;

-- An invoice is created as a draft, with nothing paid or credited, and issued by an update, so the
-- issuing checks above always run.
CREATE FUNCTION billing_invoices_check_insert() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF NEW.status <> 'DRAFT' OR NEW.number IS NOT NULL OR NEW.paid_amount <> 0 OR NEW.credited_amount <> 0 THEN
        RAISE EXCEPTION 'invoice %: an invoice is created as a draft, unnumbered, with nothing paid or credited',
            NEW.id
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER billing_invoices_created_as_draft
    BEFORE INSERT ON invoices
    FOR EACH ROW EXECUTE FUNCTION billing_invoices_check_insert();
CREATE TRIGGER billing_invoices_issued_immutable
    BEFORE UPDATE ON invoices
    FOR EACH ROW EXECUTE FUNCTION billing_invoices_check_update();
CREATE TRIGGER billing_invoices_issued_never_deleted
    BEFORE DELETE ON invoices
    FOR EACH ROW EXECUTE FUNCTION billing_invoices_check_delete();
CREATE TRIGGER billing_invoices_no_truncate
    BEFORE TRUNCATE ON invoices
    FOR EACH STATEMENT EXECUTE FUNCTION billing_reject_change();

-- The lines of an invoice, in order (Design §10.11: "lines taken from the price snapshot").
--   item               what the line charges (VISIT, MONTHLY_FEE, OVERTIME, ...), shown in the
--                      customer's language by the clients
--   quantity           units charged; amount = unit_amount * quantity
--   occurrence_id      the occurrence charged, when the line is for one (scheduling module)
--   price_snapshot_id  the price snapshot the amount comes from, when there is one (pricing module)
CREATE TABLE invoice_lines (
    id                uuid          PRIMARY KEY,
    market_id         uuid          NOT NULL REFERENCES markets (id),
    invoice_id        uuid          NOT NULL,
    line_number       integer       NOT NULL CHECK (line_number >= 1),
    item              varchar(30)   NOT NULL
        CHECK (item IN ('VISIT', 'MONTHLY_FEE', 'OVERTIME', 'EXTENSION', 'LATE_CANCELLATION_FEE',
                        'DAMAGE_RECOVERY')),
    quantity          integer       NOT NULL CHECK (quantity >= 1),
    unit_amount       numeric(19,4) NOT NULL CHECK (unit_amount >= 0),
    unit_currency     char(3)       NOT NULL REFERENCES currencies (code),
    amount            numeric(19,4) NOT NULL CHECK (amount >= 0),
    amount_currency   char(3)       NOT NULL REFERENCES currencies (code),
    occurrence_id     uuid,
    price_snapshot_id uuid,
    version           bigint        NOT NULL,
    created_at        timestamptz   NOT NULL,
    updated_at        timestamptz   NOT NULL,
    UNIQUE (invoice_id, line_number),
    FOREIGN KEY (invoice_id, market_id) REFERENCES invoices (id, market_id),
    CHECK (unit_currency = amount_currency),
    CHECK (amount = unit_amount * quantity)
);

-- Lines are written only while their invoice is a draft, and never changed.
CREATE FUNCTION billing_invoice_lines_check_insert() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM invoices WHERE id = NEW.invoice_id AND (number IS NOT NULL OR status <> 'DRAFT')) THEN
        RAISE EXCEPTION 'invoice % is issued or void: lines cannot be added', NEW.invoice_id
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER billing_invoice_lines_draft_only
    BEFORE INSERT ON invoice_lines
    FOR EACH ROW EXECUTE FUNCTION billing_invoice_lines_check_insert();
CREATE TRIGGER billing_invoice_lines_append_only
    BEFORE UPDATE OR DELETE ON invoice_lines
    FOR EACH ROW EXECUTE FUNCTION billing_reject_change();
CREATE TRIGGER billing_invoice_lines_no_truncate
    BEFORE TRUNCATE ON invoice_lines
    FOR EACH STATEMENT EXECUTE FUNCTION billing_reject_change();

-- Credit notes (Design §10.11): corrections against an issued invoice, which reduce what it owes.
-- Numbered from the market's CREDIT_NOTE series when issued (they are never drafts). Append-only.
CREATE TABLE credit_notes (
    id               uuid          PRIMARY KEY,
    market_id        uuid          NOT NULL REFERENCES markets (id),
    invoice_id       uuid          NOT NULL,
    number           varchar(32)   NOT NULL,
    number_sequence  bigint        NOT NULL CHECK (number_sequence >= 1),
    reason           varchar(30)   NOT NULL
        CHECK (reason IN ('PARTIAL_REFUND', 'GOODWILL', 'PLACEMENT_GAP', 'CORRECTION')),
    amount           numeric(19,4) NOT NULL CHECK (amount > 0),
    amount_currency  char(3)       NOT NULL REFERENCES currencies (code),
    issued_at        timestamptz   NOT NULL,
    issued_by_type   varchar(20)   NOT NULL,
    issued_by_id     varchar(200)  NOT NULL,
    source           varchar(100)  NOT NULL,
    version          bigint        NOT NULL,
    created_at       timestamptz   NOT NULL,
    updated_at       timestamptz   NOT NULL,
    UNIQUE (market_id, number),
    UNIQUE (market_id, number_sequence),
    FOREIGN KEY (invoice_id, market_id) REFERENCES invoices (id, market_id)
);
CREATE INDEX credit_notes_market_invoice ON credit_notes (market_id, invoice_id);

CREATE TRIGGER billing_credit_notes_append_only
    BEFORE UPDATE OR DELETE ON credit_notes
    FOR EACH ROW EXECUTE FUNCTION billing_reject_change();
CREATE TRIGGER billing_credit_notes_no_truncate
    BEFORE TRUNCATE ON credit_notes
    FOR EACH STATEMENT EXECUTE FUNCTION billing_reject_change();

-- Payment receipts: one row per payment (payment module, P0.28; referenced by ID) billing has
-- allocated, with its whole amount. Allocating a payment inserts its receipt first, so the unique
-- key makes a payment's allocation happen once in the market even under concurrency: a concurrent
-- allocation of the same payment waits for the first, then finds its receipt. Append-only.
CREATE TABLE payment_receipts (
    id                 uuid          PRIMARY KEY,
    market_id          uuid          NOT NULL REFERENCES markets (id),
    payment_id         uuid          NOT NULL,
    amount             numeric(19,4) NOT NULL CHECK (amount > 0),
    amount_currency    char(3)       NOT NULL REFERENCES currencies (code),
    received_at        timestamptz   NOT NULL,
    recorded_by_type   varchar(20)   NOT NULL,
    recorded_by_id     varchar(200)  NOT NULL,
    source             varchar(100)  NOT NULL,
    version            bigint        NOT NULL,
    created_at         timestamptz   NOT NULL,
    updated_at         timestamptz   NOT NULL,
    UNIQUE (market_id, payment_id)
);

CREATE TRIGGER billing_payment_receipts_append_only
    BEFORE UPDATE OR DELETE ON payment_receipts
    FOR EACH ROW EXECUTE FUNCTION billing_reject_change();
CREATE TRIGGER billing_payment_receipts_no_truncate
    BEFORE TRUNCATE ON payment_receipts
    FOR EACH STATEMENT EXECUTE FUNCTION billing_reject_change();

-- Payment allocations (Design §10.11: "a payment can be allocated across invoices"): which part of a
-- payment settles which invoice. One row per payment and invoice, each of a receipt; payment_amount
-- repeats the whole payment on each row. Append-only.
CREATE TABLE payment_allocations (
    id                     uuid          PRIMARY KEY,
    market_id              uuid          NOT NULL REFERENCES markets (id),
    payment_id             uuid          NOT NULL,
    invoice_id             uuid          NOT NULL,
    amount                 numeric(19,4) NOT NULL CHECK (amount > 0),
    amount_currency        char(3)       NOT NULL REFERENCES currencies (code),
    payment_amount         numeric(19,4) NOT NULL CHECK (payment_amount > 0),
    payment_currency       char(3)       NOT NULL REFERENCES currencies (code),
    allocated_at           timestamptz   NOT NULL,
    allocated_by_type      varchar(20)   NOT NULL,
    allocated_by_id        varchar(200)  NOT NULL,
    source                 varchar(100)  NOT NULL,
    version                bigint        NOT NULL,
    created_at             timestamptz   NOT NULL,
    updated_at             timestamptz   NOT NULL,
    UNIQUE (market_id, payment_id, invoice_id),
    FOREIGN KEY (invoice_id, market_id) REFERENCES invoices (id, market_id),
    FOREIGN KEY (market_id, payment_id) REFERENCES payment_receipts (market_id, payment_id),
    CHECK (amount_currency = payment_currency AND amount <= payment_amount)
);
CREATE INDEX payment_allocations_market_invoice ON payment_allocations (market_id, invoice_id);

CREATE TRIGGER billing_payment_allocations_append_only
    BEFORE UPDATE OR DELETE ON payment_allocations
    FOR EACH ROW EXECUTE FUNCTION billing_reject_change();
CREATE TRIGGER billing_payment_allocations_no_truncate
    BEFORE TRUNCATE ON payment_allocations
    FOR EACH STATEMENT EXECUTE FUNCTION billing_reject_change();
