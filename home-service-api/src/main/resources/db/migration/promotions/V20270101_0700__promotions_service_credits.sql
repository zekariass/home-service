-- Promotions module schema, second part: service credits (Plan P1.Q1b; contract
-- contracts/openapi/modules/promotions.yaml, P1.Q0-C, https://github.com/zekariass/home-service/pull/98):
-- the grants of a customer's credit account (amount, what remains, what is held at an open checkout,
-- source and expiry; their maker-checker lifecycle for goodwill above the approval threshold), and
-- which grants each SERVICE_CREDIT discount reserves. Referrals follow in a later part.
--
-- No value here is a business decision. D13 is decided as docs/DECISION_REGISTER.md recommends;
-- expiry periods, the approval threshold and the reminder are market configuration
-- (application.yaml, home-service.promotions.markets), every value ILLUSTRATIVE until the owner
-- sets it.
--
-- Customers and staff are other modules' records, referenced by ID only. Status changes are recorded
-- in the administration module's status history; staff actions in its AuditLog. Free-text staff
-- notes stay on the grant row, never in a log, the AuditLog or the history.
--
-- Money is <name>_amount numeric(19,4) plus <name>_currency char(3). Every amount of a grant is in
-- its account's currency (the foreign key and CHECK below); Money.requireAligned in the application
-- guards the currency's decimals.

-- The grants reference their account by (id, market_id, currency), so the account's market and
-- currency are the grant's.
ALTER TABLE service_credit_accounts ADD CONSTRAINT service_credit_accounts_id_market_currency_key
    UNIQUE (id, market_id, currency);

-- One grant of service credit (promotions.yaml AdminServiceCreditGrant). Changed only under its
-- account's lock (LOCK ORDER step 3), and its row locked after the discounts that reserve it
-- (step 5). The CHECKs keep 0 <= held <= remaining <= amount, so credit can never be spent twice.
CREATE TABLE service_credit_grants (
    id                    uuid          PRIMARY KEY,
    market_id             uuid          NOT NULL REFERENCES markets (id),
    account_id            uuid          NOT NULL,
    customer_id           uuid          NOT NULL,
    source                varchar(20)   NOT NULL
        CHECK (source IN ('REFERRAL_REFERRER', 'REFERRAL_REFERRED', 'GOODWILL', 'GUARANTEE', 'RESTORED')),
    status                varchar(20)   NOT NULL
        CHECK (status IN ('PENDING_APPROVAL', 'ACTIVE', 'EXHAUSTED', 'EXPIRED', 'REVOKED', 'REJECTED')),
    amount                numeric(19,4) NOT NULL CHECK (amount > 0),
    amount_currency       char(3)       NOT NULL REFERENCES currencies (code),
    -- What is left of the grant, held parts included; zero once it has ended.
    remaining_amount      numeric(19,4) NOT NULL,
    remaining_currency    char(3)       NOT NULL REFERENCES currencies (code),
    -- What HELD discounts reserve of it.
    held_amount           numeric(19,4) NOT NULL,
    held_currency         char(3)       NOT NULL REFERENCES currencies (code),
    -- What was left when it expired or was revoked (forfeited or removed).
    ended_amount          numeric(19,4),
    ended_currency        char(3)       REFERENCES currencies (code),
    goodwill_reason       varchar(20)   CHECK (goodwill_reason IN ('SERVICE_ISSUE', 'DELAY', 'OTHER')),
    -- The record the grant came from: support's guarantee claim, a referral, a restored discount.
    source_reference      uuid,
    -- The published API's idempotency key, unique per market and source.
    idempotency_key       varchar(100),
    granted_by_staff_id   uuid,
    decided_by_staff_id   uuid,
    decided_at            timestamptz,
    -- The expiry period, counted from activation (for a goodwill grant awaiting approval, from the
    -- approval, promotions.yaml decideAdminServiceCreditGrant).
    expiry_days           integer       NOT NULL CHECK (expiry_days BETWEEN 1 AND 3650),
    activated_at          timestamptz,
    expires_at            timestamptz,
    ended_at              timestamptz,
    revocation_reason     varchar(20)
        CHECK (revocation_reason IN ('GRANTED_IN_ERROR', 'ABUSE', 'CUSTOMER_REQUEST', 'OTHER')),
    -- The latest staff note (PromotionsStaffNote): erasable free text, never logged.
    staff_note            varchar(500)  CHECK (length(staff_note) >= 1),
    version               bigint        NOT NULL,
    created_at            timestamptz   NOT NULL,
    updated_at            timestamptz   NOT NULL,
    CONSTRAINT service_credit_grants_id_market_id_key UNIQUE (id, market_id),
    CONSTRAINT service_credit_grants_account_fkey FOREIGN KEY (account_id, market_id, amount_currency)
        REFERENCES service_credit_accounts (id, market_id, currency),
    CONSTRAINT service_credit_grants_one_currency CHECK (remaining_currency = amount_currency
        AND held_currency = amount_currency AND (ended_currency IS NULL OR ended_currency = amount_currency)
        AND (ended_amount IS NULL) = (ended_currency IS NULL)),
    CONSTRAINT service_credit_grants_amounts CHECK (
        held_amount >= 0 AND held_amount <= remaining_amount AND remaining_amount <= amount),
    CONSTRAINT service_credit_grants_active_remains CHECK (status <> 'ACTIVE' OR remaining_amount > 0),
    CONSTRAINT service_credit_grants_finished_empty CHECK (status = 'ACTIVE' OR held_amount = 0),
    CONSTRAINT service_credit_grants_ended_empty CHECK (status = 'ACTIVE' OR status = 'PENDING_APPROVAL'
        OR remaining_amount = 0),
    CONSTRAINT service_credit_grants_ended_amount CHECK ((status IN ('EXPIRED', 'REVOKED')) = (ended_amount IS NOT NULL)
        AND (ended_amount IS NULL) = (ended_at IS NULL) AND (ended_amount IS NULL OR ended_amount >= 0)),
    CONSTRAINT service_credit_grants_activation CHECK (
        (activated_at IS NULL) = (status IN ('PENDING_APPROVAL', 'REJECTED'))
        AND (activated_at IS NULL) = (expires_at IS NULL)
        AND (expires_at IS NULL OR expires_at > activated_at)),
    CONSTRAINT service_credit_grants_goodwill CHECK (
        (source = 'GOODWILL') = (granted_by_staff_id IS NOT NULL)
        AND (source = 'GOODWILL') = (goodwill_reason IS NOT NULL)
        AND (source = 'GOODWILL' OR source_reference IS NOT NULL)),
    CONSTRAINT service_credit_grants_approval_goodwill CHECK (
        status NOT IN ('PENDING_APPROVAL', 'REJECTED') OR source = 'GOODWILL'),
    CONSTRAINT service_credit_grants_decision CHECK ((decided_at IS NULL) = (decided_by_staff_id IS NULL)
        AND (status <> 'REJECTED' OR decided_at IS NOT NULL)),
    CONSTRAINT service_credit_grants_revocation CHECK ((status = 'REVOKED') = (revocation_reason IS NOT NULL))
);

CREATE UNIQUE INDEX service_credit_grants_idempotency ON service_credit_grants (market_id, source, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

-- The spendable grants of an account, soonest expiry first (Q17).
CREATE INDEX service_credit_grants_spendable ON service_credit_grants (market_id, account_id, expires_at, id)
    WHERE status = 'ACTIVE';

CREATE INDEX service_credit_grants_customer ON service_credit_grants (market_id, customer_id, id);

-- How much of which grants a SERVICE_CREDIT discount reserves (while HELD) or spent (once APPLIED):
-- written with the hold, soonest-expiring grant first, and never changed.
CREATE TABLE invoice_discount_grants (
    id              uuid          PRIMARY KEY,
    market_id       uuid          NOT NULL REFERENCES markets (id),
    discount_id     uuid          NOT NULL,
    grant_id        uuid          NOT NULL,
    amount          numeric(19,4) NOT NULL CHECK (amount > 0),
    amount_currency char(3)       NOT NULL REFERENCES currencies (code),
    created_at      timestamptz   NOT NULL,
    CONSTRAINT invoice_discount_grants_key UNIQUE (discount_id, grant_id),
    CONSTRAINT invoice_discount_grants_discount_fkey FOREIGN KEY (discount_id, market_id)
        REFERENCES invoice_discounts (id, market_id),
    CONSTRAINT invoice_discount_grants_grant_fkey FOREIGN KEY (grant_id, market_id)
        REFERENCES service_credit_grants (id, market_id)
);

CREATE INDEX invoice_discount_grants_grant ON invoice_discount_grants (market_id, grant_id);

-- What the customer asked to use at most (ServiceCreditUseInput.maximumAmount), kept so that a
-- credit hold recalculated after a code is held again with the same limit.
ALTER TABLE invoice_discounts ADD COLUMN requested_maximum_amount numeric(19,4)
    CHECK (requested_maximum_amount > 0);
ALTER TABLE invoice_discounts ADD CONSTRAINT invoice_discounts_requested_maximum_credit
    CHECK (requested_maximum_amount IS NULL OR kind = 'SERVICE_CREDIT');

-- One credit discount is held or applied on an invoice at most once (applyMyServiceCredit).
CREATE UNIQUE INDEX invoice_discounts_one_credit ON invoice_discounts (invoice_id)
    WHERE kind = 'SERVICE_CREDIT' AND status IN ('HELD', 'APPLIED');
