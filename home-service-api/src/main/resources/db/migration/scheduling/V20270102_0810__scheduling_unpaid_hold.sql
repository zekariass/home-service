-- Unpaid cycles of recurring plans (Plan P1.R1, Design §6.3): "When a cycle stays unpaid past the
-- grace period, visits pause." When one of a plan's later cycle invoices becomes overdue, billing
-- puts the plan's visits from that cycle's first local date on hold (AgreementService.setUnpaidHold).
-- NULL when nothing is on hold. The agreement's status does not change (an overdue invoice is a
-- badge, Design §8.5).
ALTER TABLE agreements ADD COLUMN unpaid_hold_from date;

-- The visits the hold skipped (status SKIPPED, same row and slot), so that releasing the hold
-- restores exactly those that are still ahead, and no visit a customer skipped or a pause skipped.
ALTER TABLE occurrences ADD COLUMN held_unpaid boolean NOT NULL DEFAULT false;
