-- No-access shares (P1.E1c; owner decision D7 and fulfilment.yaml Q8, docs/DECISION_REGISTER.md):
-- a confirmed no-access visit gets the providers' shares, recorded exactly as a late cancellation
-- is (V20270101_0200), in the same tables. It has no fee: the customer's invoice for the visit
-- already charges its full price, so a fee would charge it twice. A NO_ACCESS row has no change
-- request: it is keyed by its occurrence, which becomes NO_ACCESS at most once.
--
-- A correction to the comments of V20270101_0200 (merged, so not edited): a refused fee or share
-- raises no LATE_CANCELLATION_UNSETTLED alert. It is counted by the metric
-- homeservice.fulfilment.late-cancellations.unsettled and logged as an error with IDs only; a
-- staff-visible alert for it needs a contract change (P1.E1b Follow-ups).
ALTER TABLE fulfilment_late_cancellations ALTER COLUMN change_request_id DROP NOT NULL;

ALTER TABLE fulfilment_late_cancellations DROP CONSTRAINT fulfilment_late_cancellations_kind_check;

ALTER TABLE fulfilment_late_cancellations
    ADD CONSTRAINT fulfilment_late_cancellations_kind_check CHECK (kind IN ('SKIP', 'RESCHEDULE', 'NO_ACCESS')),
    ADD CONSTRAINT fulfilment_late_cancellations_change_request CHECK ((kind = 'NO_ACCESS') = (change_request_id IS NULL)),
    ADD CONSTRAINT fulfilment_late_cancellations_no_access_fee CHECK (kind <> 'NO_ACCESS' OR fee_amount IS NULL);

CREATE UNIQUE INDEX fulfilment_late_cancellations_one_no_access ON fulfilment_late_cancellations (market_id, occurrence_id)
    WHERE kind = 'NO_ACCESS';
