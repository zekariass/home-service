-- Service credit for the paid visits of a recurring plan that its unpaid hold took away (Plan
-- P1.R1-3; decided by the owner, 2027-01-01, PR #128 open question 2): a new grant source,
-- HELD_VISIT, granted by promotions once per visit (idempotency key unpaid-hold:<occurrenceId>,
-- the visit as source_reference). Its expiry period is market configuration
-- (guarantee-credit-expiry-days until the owner sets its own, ILLUSTRATIVE).
ALTER TABLE service_credit_grants DROP CONSTRAINT service_credit_grants_source_check;

ALTER TABLE service_credit_grants ADD CONSTRAINT service_credit_grants_source_check
    CHECK (source IN ('REFERRAL_REFERRER', 'REFERRAL_REFERRED', 'GOODWILL', 'GUARANTEE', 'RESTORED', 'HELD_VISIT'));
