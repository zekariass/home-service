-- Promotions module schema, first part (Plan P1.Q1a; contract contracts/openapi/modules/promotions.yaml,
-- P1.Q0-C, https://github.com/zekariass/home-service/pull/98): promotions (CODE and REFERRAL terms,
-- their maker-checker lifecycle and the atomic usage counter of a code), the per-customer usage
-- counters, the discounts held and applied on invoices at checkout with their split across the
-- invoice's lines, the customers' credit accounts (the lock every change to a customer's discounts
-- takes, LOCK ORDER step 3), the code-attempt counters behind the 429, and the Idempotency-Key
-- records. Service credit grants and referrals follow in P1.Q1b.
--
-- Decision D13 is not made: no value here is a business decision. Promotion terms are what staff
-- configure; the market's settings (hold time, codes per invoice, the minimum amount to pay, ...)
-- are configuration (application.yaml, home-service.promotions.markets), every value ILLUSTRATIVE.
--
-- Invoices, invoice lines, credit notes, customers and staff are other modules' records, referenced
-- by ID only, never by a foreign key into another module's tables (AGENTS.md section 6). Status
-- changes are recorded in the administration module's status history; staff actions in its AuditLog.
-- Free-text staff notes stay on the promotion row, never in a log, the AuditLog or the history.
--
-- Money is <name>_amount numeric(19,4) plus <name>_currency char(3). Every amount of a promotion is
-- in its one currency, the market's (CHECKs below); Money.requireAligned in the application guards
-- the currency's decimals.

CREATE TABLE promotions (
    id                          uuid          PRIMARY KEY,
    market_id                   uuid          NOT NULL REFERENCES markets (id),
    reference                   varchar(16)   NOT NULL,
    kind                        varchar(10)   NOT NULL CHECK (kind IN ('CODE', 'REFERRAL')),
    status                      varchar(20)   NOT NULL
        CHECK (status IN ('DRAFT', 'PENDING_APPROVAL', 'ACTIVE', 'PAUSED', 'ENDED')),
    -- The market's currency when the promotion was created: every amount below is in it.
    currency                    char(3)       NOT NULL REFERENCES currencies (code),
    -- The names in the market's languages, JSON: [{"language": "en", "name": "..."}].
    names                       text          NOT NULL,
    -- CODE terms (promotions.yaml AdminPromotionInput). Stored in upper case, unique in the market.
    code                        varchar(20)   CHECK (code ~ '^[A-Z0-9]{4,20}$'),
    discount_type               varchar(20)   CHECK (discount_type IN ('PERCENTAGE', 'FIXED_AMOUNT')),
    discount_percent            numeric(7,4)  CHECK (discount_percent > 0 AND discount_percent <= 100),
    maximum_discount_amount     numeric(19,4) CHECK (maximum_discount_amount > 0),
    maximum_discount_currency   char(3)       REFERENCES currencies (code),
    fixed_amount_amount         numeric(19,4) CHECK (fixed_amount_amount > 0),
    fixed_amount_currency       char(3)       REFERENCES currencies (code),
    eligibility_first_booking   boolean,
    -- JSON arrays of catalogue service codes and of DiscountableItem values.
    eligibility_service_codes   text,
    eligibility_items           text,
    minimum_spend_amount        numeric(19,4) CHECK (minimum_spend_amount > 0),
    minimum_spend_currency      char(3)       REFERENCES currencies (code),
    usage_limit                 integer       CHECK (usage_limit >= 1),
    usage_limit_per_customer    integer       CHECK (usage_limit_per_customer >= 1),
    -- Uses that count against usage_limit: HELD plus APPLIED discounts (USAGE LIMITS). Changed only
    -- by single conditional UPDATEs (holding and giving back a use), never read-then-written; the
    -- CHECK below keeps it within the limit whatever the order of concurrent checkouts.
    uses_counted                integer       NOT NULL DEFAULT 0 CHECK (uses_counted >= 0),
    -- REFERRAL terms (ReferralTerms; used by P1.Q1b).
    referrer_reward_amount      numeric(19,4) CHECK (referrer_reward_amount > 0),
    referrer_reward_currency    char(3)       REFERENCES currencies (code),
    referred_reward_amount      numeric(19,4) CHECK (referred_reward_amount > 0),
    referred_reward_currency    char(3)       REFERENCES currencies (code),
    reward_expiry_days          integer       CHECK (reward_expiry_days BETWEEN 1 AND 3650),
    claim_window_days           integer       CHECK (claim_window_days BETWEEN 1 AND 3650),
    max_claims_per_referrer     integer       CHECK (max_claims_per_referrer BETWEEN 1 AND 10000),
    valid_from                  timestamptz,
    valid_until                 timestamptz,
    -- Staff who created, edited or submitted it (JSON array of IDs): none of them may approve it.
    maker_ids                   text          NOT NULL,
    created_by_staff_id         uuid          NOT NULL,
    submitted_at                timestamptz,
    approved_by_staff_id        uuid,
    approved_at                 timestamptz,
    ended_at                    timestamptz,
    -- The latest staff note (PromotionsStaffNote): erasable free text, never logged.
    staff_note                  varchar(500)  CHECK (length(staff_note) >= 1),
    version                     bigint        NOT NULL,
    created_at                  timestamptz   NOT NULL,
    updated_at                  timestamptz   NOT NULL,
    CONSTRAINT promotions_market_reference_key UNIQUE (market_id, reference),
    CONSTRAINT promotions_id_market_id_key UNIQUE (id, market_id),
    CONSTRAINT promotions_within_usage_limit CHECK (usage_limit IS NULL OR uses_counted <= usage_limit),
    CONSTRAINT promotions_one_currency CHECK (
        (maximum_discount_currency IS NULL OR maximum_discount_currency = currency)
        AND (fixed_amount_currency IS NULL OR fixed_amount_currency = currency)
        AND (minimum_spend_currency IS NULL OR minimum_spend_currency = currency)
        AND (referrer_reward_currency IS NULL OR referrer_reward_currency = currency)
        AND (referred_reward_currency IS NULL OR referred_reward_currency = currency)),
    CONSTRAINT promotions_money_complete CHECK (
        (maximum_discount_amount IS NULL) = (maximum_discount_currency IS NULL)
        AND (fixed_amount_amount IS NULL) = (fixed_amount_currency IS NULL)
        AND (minimum_spend_amount IS NULL) = (minimum_spend_currency IS NULL)
        AND (referrer_reward_amount IS NULL) = (referrer_reward_currency IS NULL)
        AND (referred_reward_amount IS NULL) = (referred_reward_currency IS NULL)),
    CONSTRAINT promotions_referral_has_no_code CHECK (kind = 'CODE' OR (code IS NULL AND discount_type IS NULL
        AND usage_limit IS NULL AND usage_limit_per_customer IS NULL AND uses_counted = 0)),
    CONSTRAINT promotions_code_has_no_referral CHECK (kind = 'REFERRAL' OR (referrer_reward_amount IS NULL
        AND referred_reward_amount IS NULL AND reward_expiry_days IS NULL AND claim_window_days IS NULL
        AND max_claims_per_referrer IS NULL)),
    -- Uses are held only while a promotion is (or was) ACTIVE: a draft has none.
    CONSTRAINT promotions_unapproved_unused CHECK (status NOT IN ('DRAFT', 'PENDING_APPROVAL') OR uses_counted = 0),
    CONSTRAINT promotions_validity_order CHECK (valid_from IS NULL OR valid_until IS NULL OR valid_until > valid_from),
    CONSTRAINT promotions_approval_complete CHECK ((approved_at IS NULL) = (approved_by_staff_id IS NULL)),
    CONSTRAINT promotions_active_was_approved CHECK (status NOT IN ('ACTIVE', 'PAUSED') OR approved_at IS NOT NULL)
);

-- A promotion code is unique in the market, whatever the promotion's status (matched in upper case).
CREATE UNIQUE INDEX promotions_market_code ON promotions (market_id, code) WHERE code IS NOT NULL;

-- The market has at most one ACTIVE referral programme (promotions.yaml REFERRALS).
CREATE UNIQUE INDEX promotions_one_active_referral ON promotions (market_id)
    WHERE kind = 'REFERRAL' AND status = 'ACTIVE';

CREATE INDEX promotions_market_status ON promotions (market_id, status, id);

-- A code's uses per customer (usageLimitPerCustomer), created on a customer's first use of the code
-- and changed only by single conditional UPDATEs, like promotions.uses_counted. The limit is copied
-- from the promotion, whose terms never change once submitted, so the CHECK can enforce it.
CREATE TABLE promotion_customer_uses (
    id                       uuid        PRIMARY KEY,
    market_id                uuid        NOT NULL REFERENCES markets (id),
    promotion_id             uuid        NOT NULL,
    customer_id              uuid        NOT NULL,
    usage_limit_per_customer integer     NOT NULL CHECK (usage_limit_per_customer >= 1),
    uses_counted             integer     NOT NULL CHECK (uses_counted >= 0),
    created_at               timestamptz NOT NULL,
    CONSTRAINT promotion_customer_uses_key UNIQUE (promotion_id, customer_id),
    CONSTRAINT promotion_customer_uses_within_limit CHECK (uses_counted <= usage_limit_per_customer),
    CONSTRAINT promotion_customer_uses_promotion_fkey FOREIGN KEY (promotion_id, market_id)
        REFERENCES promotions (id, market_id)
);

-- A customer's service credit account in one currency (promotions.yaml USAGE LIMITS): created on
-- first use and locked (FOR UPDATE) by every path that creates or changes one of the customer's
-- discounts, so two checkouts of the same customer are serialised (LOCK ORDER step 3). Its credit
-- grants follow in P1.Q1b.
CREATE TABLE service_credit_accounts (
    id          uuid        PRIMARY KEY,
    market_id   uuid        NOT NULL REFERENCES markets (id),
    customer_id uuid        NOT NULL,
    currency    char(3)     NOT NULL REFERENCES currencies (code),
    created_at  timestamptz NOT NULL,
    CONSTRAINT service_credit_accounts_key UNIQUE (market_id, customer_id, currency)
);

-- One promotion code (or, from P1.Q1b, one use of service credit) on one invoice (InvoiceDiscount).
CREATE TABLE invoice_discounts (
    id                 uuid          PRIMARY KEY,
    market_id          uuid          NOT NULL REFERENCES markets (id),
    invoice_id         uuid          NOT NULL,
    payer_customer_id  uuid          NOT NULL,
    kind               varchar(20)   NOT NULL CHECK (kind IN ('PROMOTION_CODE', 'SERVICE_CREDIT')),
    status             varchar(10)   NOT NULL CHECK (status IN ('HELD', 'APPLIED', 'RELEASED', 'RESTORED')),
    promotion_id       uuid,
    amount             numeric(19,4) NOT NULL CHECK (amount > 0),
    amount_currency    char(3)       NOT NULL REFERENCES currencies (code),
    capped_by          varchar(30)
        CHECK (capped_by IN ('MAXIMUM_DISCOUNT', 'ELIGIBLE_BASE', 'MINIMUM_AMOUNT_TO_PAY', 'AVAILABLE_CREDIT',
                             'REQUESTED_AMOUNT')),
    held_until         timestamptz   NOT NULL,
    -- Once APPLIED: billing's credit note (its ID and number in the market's credit-note series).
    credit_note_id     uuid,
    credit_note_number varchar(32),
    applied_at         timestamptz,
    release_reason     varchar(30)
        CHECK (release_reason IN ('REMOVED', 'HOLD_EXPIRED', 'PROMOTION_NOT_ACTIVE', 'CREDIT_UNAVAILABLE',
                                  'INVOICE_CLOSED', 'REPLACED')),
    released_at        timestamptz,
    version            bigint        NOT NULL,
    created_at         timestamptz   NOT NULL,
    updated_at         timestamptz   NOT NULL,
    CONSTRAINT invoice_discounts_id_market_id_key UNIQUE (id, market_id),
    CONSTRAINT invoice_discounts_promotion_fkey FOREIGN KEY (promotion_id, market_id)
        REFERENCES promotions (id, market_id),
    CONSTRAINT invoice_discounts_code_has_promotion CHECK ((kind = 'PROMOTION_CODE') = (promotion_id IS NOT NULL)),
    CONSTRAINT invoice_discounts_applied_complete CHECK (
        (credit_note_id IS NULL) = (applied_at IS NULL) AND (credit_note_id IS NULL) = (credit_note_number IS NULL)),
    CONSTRAINT invoice_discounts_applied_has_credit_note
        CHECK (status NOT IN ('APPLIED', 'RESTORED') OR credit_note_id IS NOT NULL),
    CONSTRAINT invoice_discounts_held_not_applied CHECK (status <> 'HELD' OR credit_note_id IS NULL),
    CONSTRAINT invoice_discounts_release_complete CHECK (
        (status = 'RELEASED') = (release_reason IS NOT NULL) AND (release_reason IS NULL) = (released_at IS NULL))
);

-- One code is held or applied on an invoice at most once.
CREATE UNIQUE INDEX invoice_discounts_one_per_promotion ON invoice_discounts (invoice_id, promotion_id)
    WHERE promotion_id IS NOT NULL AND status IN ('HELD', 'APPLIED');

CREATE INDEX invoice_discounts_market_invoice ON invoice_discounts (market_id, invoice_id);
CREATE INDEX invoice_discounts_market_promotion ON invoice_discounts (market_id, promotion_id, id);

-- How much a discount takes from each eligible line of its invoice (Q11): in proportion to each
-- line's amount, rounded down per line, the remainder on the last eligible line. Written with the
-- hold and never changed; the per-line split of billing's credit note is a billing follow-up.
CREATE TABLE invoice_discount_lines (
    id              uuid          PRIMARY KEY,
    market_id       uuid          NOT NULL REFERENCES markets (id),
    discount_id     uuid          NOT NULL,
    line_number     integer       NOT NULL CHECK (line_number >= 1),
    amount          numeric(19,4) NOT NULL CHECK (amount > 0),
    amount_currency char(3)       NOT NULL REFERENCES currencies (code),
    created_at      timestamptz   NOT NULL,
    CONSTRAINT invoice_discount_lines_key UNIQUE (discount_id, line_number),
    CONSTRAINT invoice_discount_lines_discount_fkey FOREIGN KEY (discount_id, market_id)
        REFERENCES invoice_discounts (id, market_id)
);

-- Promotion codes tried per customer and hour, right or wrong (codeAttemptsPerHour, an API limit
-- that stops codes being guessed; 429 beyond it). A customer's older hours are deleted when they
-- try a code in a new hour, so a customer keeps at most one row.
CREATE TABLE promotion_code_attempts (
    market_id    uuid        NOT NULL REFERENCES markets (id),
    customer_id  uuid        NOT NULL,
    window_start timestamptz NOT NULL,
    attempts     integer     NOT NULL CHECK (attempts >= 1),
    PRIMARY KEY (market_id, customer_id, window_start)
);

-- Idempotency-Key records (fulfilment.yaml IdempotencyKey): per market, operation, caller and key,
-- an HMAC fingerprint of the request (never the request) with the ID of the server key it was
-- computed with, and the first request's final answer: the record it created, or the refusal it got
-- (status, problem type, title, detail and properties, which hold pointers and codes only). Expired
-- keys are deleted by an hourly timer per market.
CREATE TABLE promotion_idempotency_keys (
    id                 uuid        PRIMARY KEY,
    market_id          uuid        NOT NULL REFERENCES markets (id),
    operation          varchar(60) NOT NULL,
    caller             varchar(80) NOT NULL,
    idempotency_key    varchar(64) NOT NULL CHECK (idempotency_key ~ '^[A-Za-z0-9-]{16,64}$'),
    fingerprint        bytea       NOT NULL,
    fingerprint_key_id varchar(40) NOT NULL,
    result_id          uuid,
    refusal            jsonb,
    created_at         timestamptz NOT NULL,
    expires_at         timestamptz NOT NULL,
    CONSTRAINT promotion_idempotency_keys_key UNIQUE (market_id, operation, caller, idempotency_key),
    CONSTRAINT promotion_idempotency_keys_one_answer CHECK ((result_id IS NULL) <> (refusal IS NULL))
);

CREATE INDEX promotion_idempotency_keys_expiry ON promotion_idempotency_keys (market_id, expires_at);
