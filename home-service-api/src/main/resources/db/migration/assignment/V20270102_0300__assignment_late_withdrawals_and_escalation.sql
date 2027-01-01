-- Late withdrawals and their escalation (Plan P1.C1, part C1b-2c; contracts/openapi/modules/
-- assignment.yaml, PROVIDER WITHDRAWAL; decided by the owner on 2026-12-31, register C0-C Q13).
--
-- A provider who withdraws from an accepted job within `lateWithdrawalHoursBefore` of the start
-- (ILLUSTRATIVE, 24 hours, per market), in the app or by asking operations to release them, has the
-- assignment flagged: the provider's reliability record is the count of these flags, nothing more.
ALTER TABLE assignments ADD COLUMN late_withdrawal boolean NOT NULL DEFAULT false;

-- Only a released assignment can be a late withdrawal.
ALTER TABLE assignments ADD CONSTRAINT assignments_late_withdrawal_released
    CHECK (NOT late_withdrawal OR status = 'RELEASED');

-- The count per provider reads only the flagged rows.
CREATE INDEX assignments_late_withdrawals ON assignments (market_id, provider_id) WHERE late_withdrawal;

-- When the staffing record was first escalated (ESCALATION AND THE QUEUE, `escalatedAt`); a late
-- withdrawal escalates it at once. Kept once set.
ALTER TABLE assignment_staffing_records ADD COLUMN escalated_at timestamptz;
