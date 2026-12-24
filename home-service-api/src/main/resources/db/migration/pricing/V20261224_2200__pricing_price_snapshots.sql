-- Pricing (Design §5.6, §10.6, §15.5): immutable price snapshots and their lines. Written only
-- through the pricing module's PricingService. Price books themselves are configuration versions
-- (config_versions, type 'pricing.price-book', key = the service code); no price is seeded here
-- (launch prices are owner decision D8).
--
-- Tables
--   price_snapshots       one row per stored price: the total, the rounding, and everything it was
--                         calculated from (the price book version and content hash, the form
--                         version, the pricing dimensions and the conditions), so the price can be
--                         calculated again from its stored versions.
--   price_snapshot_lines  the lines of a snapshot, in evaluation order.
--
-- Integrity rules enforced here as well as in the application:
--   * Snapshots and lines are immutable: UPDATE, DELETE and TRUNCATE are rejected for every role,
--     including the table owner. A changed price is a new snapshot.
--   * A snapshot's lines are written only by the database transaction that wrote the snapshot
--     (created_txid, the top-level transaction ID, set by a trigger whatever the insert says), so
--     a line cannot be added to an old snapshot later.
--   * At commit (deferred constraint triggers on both tables), a snapshot's total equals the sum
--     of its lines that count towards it (all but informational lines, a tax already included in
--     the price), its line positions run 0, 1, 2, ... without gaps, and every amount is aligned to the currency's
--     exponent (no ETB 10.005, no UGX 0.5). A numeric(19,4) column rounds an input with more than
--     four decimal places before any check sees it, so the application's Money.requireAligned is
--     the primary guard; the database checks the stored value. The check runs for the snapshot
--     and again for every line, so SET CONSTRAINTS ... IMMEDIATE cannot check a snapshot early
--     and leave lines inserted afterwards unchecked.
--   * A snapshot names a published (or since archived) price book version of its own service and
--     market, with that version's content hash, and a published (or since archived) form version
--     of the same service: checked
--     against config_versions (including the market) on insert. There is no foreign key to
--     config_versions: its rows can't be updated or deleted, and a foreign key would make
--     TRUNCATE config_versions fail with feature_not_supported instead of its own restrict
--     violation.
--   * Every line is in the snapshot's currency.
--
-- Like the other append-only tables, a future retention job that must change rows has to run as
-- the table owner with ALTER TABLE ... DISABLE TRIGGER inside its own reviewed migration. Flyway
-- clean (tests and local resets only) drops the tables.

CREATE FUNCTION pricing_reject_change() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION '% is immutable: % is not allowed', TG_TABLE_NAME, TG_OP
        USING ERRCODE = 'restrict_violation';
END;
$$;

CREATE TABLE price_snapshots (
    id                    uuid          PRIMARY KEY,
    market_id             uuid          NOT NULL REFERENCES markets (id),
    service_code          varchar(60)   NOT NULL,
    variant_code          varchar(60)   NOT NULL,
    -- The price book version used (config_versions, type 'pricing.price-book').
    price_book_version_id uuid          NOT NULL,
    price_book_key        text          NOT NULL,
    price_book_number     integer       NOT NULL CHECK (price_book_number > 0),
    price_book_hash       text          NOT NULL CHECK (price_book_hash ~ '^[0-9a-f]{64}$'),
    -- The form version the answers were given to (config_versions, type 'catalogue.form').
    form_version_id       uuid          NOT NULL,
    form_key              text          NOT NULL,
    form_number           integer       NOT NULL CHECK (form_number > 0),
    -- The pricing dimensions the answers gave that the price book declares, as canonical JSON:
    -- all the price was calculated from. Never the answers themselves, nor dimensions the book
    -- does not read (for example one set by a sensitive question).
    dimensions            text          NOT NULL CHECK (dimensions IS JSON OBJECT),
    -- The conditions that held (PriceCondition names, in declaration order, comma-separated).
    conditions            varchar(200)  NOT NULL CHECK (conditions ~ '^([A-Z][A-Z_]*(,[A-Z][A-Z_]*)*)?$'),
    total_amount          numeric(19,4) NOT NULL CHECK (total_amount >= 0),
    total_currency        char(3)       NOT NULL REFERENCES currencies (code),
    -- The customer-facing rounding (Design §10.6) and the rounding mode of percentage lines.
    rounding_increment    numeric(19,4) NOT NULL CHECK (rounding_increment > 0),
    rounding_mode         varchar(20)   NOT NULL
        CHECK (rounding_mode IN ('UP', 'DOWN', 'CEILING', 'FLOOR', 'HALF_UP', 'HALF_DOWN', 'HALF_EVEN')),
    line_rounding_mode    varchar(20)   NOT NULL
        CHECK (line_rounding_mode IN ('UP', 'DOWN', 'CEILING', 'FLOOR', 'HALF_UP', 'HALF_DOWN', 'HALF_EVEN')),
    -- The time the price book version in effect was chosen for.
    priced_at             timestamptz   NOT NULL,
    version               bigint        NOT NULL,
    created_at            timestamptz   NOT NULL,
    updated_at            timestamptz   NOT NULL,
    created_txid          xid8          NOT NULL DEFAULT pg_current_xact_id(),
    CONSTRAINT price_snapshots_market UNIQUE (id, market_id),
    -- Target of the lines' foreign key: a line is in its snapshot's currency.
    CONSTRAINT price_snapshots_currency UNIQUE (id, total_currency),
    CONSTRAINT price_snapshots_price_book_of_service CHECK (price_book_key = service_code),
    CONSTRAINT price_snapshots_form_of_service CHECK (form_key = service_code)
);

CREATE INDEX price_snapshots_price_book_idx ON price_snapshots (price_book_version_id);

CREATE TABLE price_snapshot_lines (
    snapshot_id   uuid          NOT NULL,
    line_index    integer       NOT NULL CHECK (line_index >= 0),
    rule_code     varchar(60)   NOT NULL,
    rule_type     varchar(20)   NOT NULL
        CHECK (rule_type IN ('BASE', 'PER_UNIT', 'TIERED', 'MINIMUM', 'SURCHARGE', 'DISCOUNT', 'ROUNDING', 'TAX')),
    -- The line's text by language tag, from the price book, as canonical JSON.
    labels        text          NOT NULL CHECK (labels IS JSON OBJECT),
    quantity      bigint        CHECK (quantity > 0),
    unit_amount   numeric(19,4),
    unit_currency char(3)       REFERENCES currencies (code),
    percent       numeric(9,4)  CHECK (percent >= 0 AND percent <= 100),
    line_amount   numeric(19,4) NOT NULL,
    line_currency char(3)       NOT NULL REFERENCES currencies (code),
    -- A tax already included in the price: shown, not added to the total.
    informational boolean       NOT NULL,
    PRIMARY KEY (snapshot_id, line_index),
    CONSTRAINT price_snapshot_lines_snapshot FOREIGN KEY (snapshot_id, line_currency)
        REFERENCES price_snapshots (id, total_currency),
    CONSTRAINT price_snapshot_lines_unit CHECK ((unit_amount IS NULL) = (unit_currency IS NULL)
        AND (unit_currency IS NULL OR unit_currency = line_currency)),
    CONSTRAINT price_snapshot_lines_informational_tax CHECK (NOT informational OR rule_type = 'TAX')
);

-- On insert: stamp the creating transaction, and check the versions against config_versions.
CREATE FUNCTION price_snapshots_before_insert() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    NEW.created_txid := pg_current_xact_id();
    IF NOT EXISTS (
        SELECT 1 FROM config_versions v
        WHERE v.id = NEW.price_book_version_id
          AND v.market_id = NEW.market_id
          AND v.config_type = 'pricing.price-book'
          AND v.config_key = NEW.price_book_key
          AND v.version_number = NEW.price_book_number
          AND v.content_hash = NEW.price_book_hash
          AND v.status IN ('PUBLISHED', 'ARCHIVED')) THEN
        RAISE EXCEPTION 'price_snapshots: % is not a published version of price book % with this hash',
            NEW.price_book_version_id, NEW.price_book_key
            USING ERRCODE = 'foreign_key_violation';
    END IF;
    IF NOT EXISTS (
        SELECT 1 FROM config_versions v
        WHERE v.id = NEW.form_version_id
          AND v.market_id = NEW.market_id
          AND v.config_type = 'catalogue.form'
          AND v.config_key = NEW.form_key
          AND v.version_number = NEW.form_number
          AND v.status IN ('PUBLISHED', 'ARCHIVED')) THEN
        RAISE EXCEPTION 'price_snapshots: % is not published version % of form %',
            NEW.form_version_id, NEW.form_number, NEW.form_key
            USING ERRCODE = 'foreign_key_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER price_snapshots_insert
    BEFORE INSERT ON price_snapshots
    FOR EACH ROW EXECUTE FUNCTION price_snapshots_before_insert();

-- The total is the sum of the lines, positions have no gaps, amounts are aligned.
CREATE FUNCTION price_snapshots_verify(snapshot uuid) RETURNS void
    LANGUAGE plpgsql
AS $$
DECLARE
    s price_snapshots%ROWTYPE;
    currency_exponent integer;
    line_sum  numeric;
    line_count integer;
    max_index integer;
    unaligned integer;
BEGIN
    SELECT * INTO s FROM price_snapshots WHERE id = snapshot;
    SELECT c.exponent INTO currency_exponent FROM currencies c WHERE c.code = s.total_currency;
    SELECT coalesce(sum(l.line_amount) FILTER (WHERE NOT l.informational), 0), count(*), max(l.line_index),
           count(*) FILTER (WHERE l.line_amount <> round(l.line_amount, currency_exponent)
                               OR l.unit_amount <> round(l.unit_amount, currency_exponent))
      INTO line_sum, line_count, max_index, unaligned
      FROM price_snapshot_lines l
     WHERE l.snapshot_id = snapshot;
    IF line_sum <> s.total_amount THEN
        RAISE EXCEPTION 'price_snapshots: the total of % is not the sum of its lines', snapshot
            USING ERRCODE = 'check_violation';
    END IF;
    IF line_count > 0 AND max_index <> line_count - 1 THEN
        RAISE EXCEPTION 'price_snapshots: the lines of % have gaps', snapshot
            USING ERRCODE = 'check_violation';
    END IF;
    IF unaligned > 0 OR s.total_amount <> round(s.total_amount, currency_exponent)
            OR s.rounding_increment <> round(s.rounding_increment, currency_exponent) THEN
        RAISE EXCEPTION 'price_snapshots: an amount of % has more decimal places than % allows', snapshot,
            s.total_currency
            USING ERRCODE = 'check_violation';
    END IF;
END;
$$;

-- At commit, for the snapshot ...
CREATE FUNCTION price_snapshots_check_lines() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    PERFORM price_snapshots_verify(NEW.id);
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER price_snapshots_lines_balance
    AFTER INSERT ON price_snapshots
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION price_snapshots_check_lines();

-- ... and again for each line, so a line inserted after an early (IMMEDIATE) check is checked too.
CREATE FUNCTION price_snapshot_lines_check_snapshot() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    PERFORM price_snapshots_verify(NEW.snapshot_id);
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER price_snapshot_lines_balance
    AFTER INSERT ON price_snapshot_lines
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION price_snapshot_lines_check_snapshot();

-- Lines only from the database transaction that wrote their snapshot.
CREATE FUNCTION price_snapshot_lines_before_insert() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM price_snapshots s
        WHERE s.id = NEW.snapshot_id AND s.created_txid = pg_current_xact_id()) THEN
        RAISE EXCEPTION 'price_snapshot_lines: lines of % can only be written with the snapshot', NEW.snapshot_id
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER price_snapshot_lines_insert
    BEFORE INSERT ON price_snapshot_lines
    FOR EACH ROW EXECUTE FUNCTION price_snapshot_lines_before_insert();

CREATE TRIGGER price_snapshots_immutable
    BEFORE UPDATE OR DELETE ON price_snapshots
    FOR EACH ROW EXECUTE FUNCTION pricing_reject_change();

CREATE TRIGGER price_snapshots_no_truncate
    BEFORE TRUNCATE ON price_snapshots
    FOR EACH STATEMENT EXECUTE FUNCTION pricing_reject_change();

CREATE TRIGGER price_snapshot_lines_immutable
    BEFORE UPDATE OR DELETE ON price_snapshot_lines
    FOR EACH ROW EXECUTE FUNCTION pricing_reject_change();

CREATE TRIGGER price_snapshot_lines_no_truncate
    BEFORE TRUNCATE ON price_snapshot_lines
    FOR EACH STATEMENT EXECUTE FUNCTION pricing_reject_change();
