-- A credit note's new reason PROMOTION_CODE (Plan P1.Q1a; contracts/openapi/modules/promotions.yaml,
-- WHERE A DISCOUNT APPEARS): the credit note that a promotion code's discount becomes when a payment
-- attempt starts. Added together with CreditNoteReason.PROMOTION_CODE and billing.yaml's
-- CreditNoteReason enum. SERVICE_CREDIT follows with service credits (P1.Q1b).
ALTER TABLE credit_notes DROP CONSTRAINT credit_notes_reason_check;
ALTER TABLE credit_notes ADD CONSTRAINT credit_notes_reason_check
    CHECK (reason IN ('PARTIAL_REFUND', 'GOODWILL', 'PLACEMENT_GAP', 'CORRECTION', 'PROMOTION_CODE'));
