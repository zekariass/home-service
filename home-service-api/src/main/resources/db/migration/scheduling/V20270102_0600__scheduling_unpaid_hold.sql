-- Unpaid cycles of recurring plans (Plan P1.R1, Design §6.3): "When a cycle stays unpaid past the
-- grace period, visits pause." When one of a plan's cycle invoices becomes overdue, billing puts the
-- plan's visits from that cycle's first local date on hold (AgreementService.setUnpaidHold): the
-- visits not yet started are skipped and give up their slots, rolling generation makes none on or
-- after the date, and when the invoice is paid the hold is released and generation makes the visits
-- still ahead again. NULL when nothing is on hold. The agreement's status does not change (an
-- overdue invoice is a badge, Design §8.5).
ALTER TABLE agreements ADD COLUMN unpaid_hold_from date;
