-- When the unpaid hold of a recurring plan skipped a visit (Plan P1.R1-3; decided by the owner,
-- 2027-01-01, PR #128 open question 2: paid visits missed during a hold get service credit).
-- Billing compares it with the issue time of the visit's cycle invoice: an invoice issued before
-- the visit was held charged it, one issued later (the catch-up on a release) did not. Set with
-- held_unpaid and cleared with it when the visit is restored.
ALTER TABLE occurrences ADD COLUMN held_unpaid_at timestamptz;

-- Visits held before this column existed (PR #128 has not reached production): their last change,
-- which is the hold or a later lock change.
UPDATE occurrences SET held_unpaid_at = updated_at WHERE held_unpaid;

ALTER TABLE occurrences ADD CONSTRAINT occurrences_held_unpaid_at
    CHECK (held_unpaid = (held_unpaid_at IS NOT NULL));
