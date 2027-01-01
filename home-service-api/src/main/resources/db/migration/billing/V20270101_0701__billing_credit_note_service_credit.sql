-- A credit note's new reason SERVICE_CREDIT (Plan P1.Q1b; contracts/openapi/modules/promotions.yaml,
-- WHERE A DISCOUNT APPEARS): the credit note that a customer's service credit becomes when a payment
-- attempt starts. Added together with CreditNoteReason.SERVICE_CREDIT and billing.yaml's
-- CreditNoteReason enum.
ALTER TABLE credit_notes DROP CONSTRAINT credit_notes_reason_check;
ALTER TABLE credit_notes ADD CONSTRAINT credit_notes_reason_check
    CHECK (reason IN ('PARTIAL_REFUND', 'GOODWILL', 'PLACEMENT_GAP', 'CORRECTION', 'PROMOTION_CODE',
                      'SERVICE_CREDIT'));
