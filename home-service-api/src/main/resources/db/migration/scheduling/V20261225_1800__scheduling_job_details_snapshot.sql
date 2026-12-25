-- The job-details snapshot on the agreement (Plan P1.SL2, a prerequisite of P1.C1; Design §3.2, §7.2,
-- §8.1, §12.2, §12.4, §15.7).
--
-- When booking creates the agreement from an accepted offer (P1.A1), scheduling stores what the job
-- is, next to where it is (P1.SL): the service and variant codes, the service's risk tier, the
-- recipient's first name and the customer's notes. The assignment module reads them through
-- AgreementService (agreedService, jobCard) for eligibility and the candidate search of an
-- occurrence, the staff queue, and the provider's job details, since it may never call booking
-- (assignment.yaml, MODULE DEPENDENCIES and CUSTOMER DATA IN OFFERS AND JOBS).
--
-- service_code, variant_code  the catalogue codes of the accepted offer's service and variant, as
--     booking passes them. Codes, not foreign keys: catalogue codes never change (catalogue.yaml
--     Code), and an agreement keeps them whatever later happens to the catalogue.
-- risk_tier_code  the catalogue code of the service's risk tier when the agreement was made, read
--     by scheduling from the catalogue (CatalogueService), not passed by booking.
--     OPEN-QUESTION (P1.SL2, Q1): which tier applies to an existing agreement's later visits when a
--     service's tier changes is not settled. Placeholder: this records the tier at creation and
--     never follows the catalogue; provider eligibility (P1.B1) checks the service's current tier.
-- recipient_first_name  the first name of the person at home, for the provider's job card
--     (assignment.yaml MyJobDetails.customerFirstName). Optional.
--     OPEN-QUESTION (P1.SL2, Q3): where booking takes it from is not settled (booking Q14).
-- customer_notes  the customer's notes for the visit, unmasked, as written in the request (booking
--     customerNotes). Optional. Assignment masks phone-number-like text before a provider sees them.
-- job_details_taken_at  when the snapshot was taken (the agreement's creation).
--
-- PERSONAL DATA (Design §7.2, §12.2, §15.5): recipient_first_name and customer_notes. The
-- scheduling module does not log them or put them in events, and fixtures use only obviously fake
-- values. A constraint violation's row detail is suppressed for every connection by H-3
-- (logServerErrorDetail=false).
-- OPEN-QUESTION (P1.SL2, Q5): how long the first name and the notes are kept after the agreement
-- ends is not decided (as P1.SL's Q2 for the location). Placeholder: kept with the agreement; a
-- retention or erasure job runs as the table owner and disables the trigger below.
--
-- All columns are NULL for an agreement made before this migration (or without job details): its
-- job details are unknown, and AgreementService answers so. The codes and the time are all set or
-- all NULL; the first name and the notes may be set only with them. Text columns with named checks,
-- so a violation always names its constraint.

ALTER TABLE agreements
    ADD COLUMN service_code         text,
    ADD COLUMN variant_code         text,
    ADD COLUMN risk_tier_code       text,
    ADD COLUMN recipient_first_name text,
    ADD COLUMN customer_notes       text,
    ADD COLUMN job_details_taken_at timestamptz;

ALTER TABLE agreements
    ADD CONSTRAINT agreements_service_code_format
        CHECK (char_length(service_code) <= 60 AND service_code ~ '^[a-z][a-z0-9]*(-[a-z0-9]+)*$'),
    ADD CONSTRAINT agreements_variant_code_format
        CHECK (char_length(variant_code) <= 60 AND variant_code ~ '^[a-z][a-z0-9]*(-[a-z0-9]+)*$'),
    ADD CONSTRAINT agreements_risk_tier_code_format
        CHECK (char_length(risk_tier_code) <= 60 AND risk_tier_code ~ '^[a-z][a-z0-9]*(-[a-z0-9]+)*$'),
    ADD CONSTRAINT agreements_recipient_first_name_length
        CHECK (char_length(recipient_first_name) <= 100 AND btrim(recipient_first_name) <> ''),
    ADD CONSTRAINT agreements_customer_notes_length
        CHECK (char_length(customer_notes) <= 1000 AND btrim(customer_notes) <> ''),
    ADD CONSTRAINT agreements_job_details_all_or_none CHECK (
        (service_code IS NULL AND variant_code IS NULL AND risk_tier_code IS NULL AND job_details_taken_at IS NULL
            AND recipient_first_name IS NULL AND customer_notes IS NULL)
        OR (service_code IS NOT NULL AND variant_code IS NOT NULL AND risk_tier_code IS NOT NULL
            AND job_details_taken_at IS NOT NULL));

-- The snapshot is taken once, when the agreement is inserted, and never changes afterwards. A change
-- of the notes or the recipient after acceptance needs a change-request kind (not built yet).
CREATE FUNCTION scheduling_agreements_keep_job_details() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF (NEW.service_code, NEW.variant_code, NEW.risk_tier_code, NEW.recipient_first_name, NEW.customer_notes,
        NEW.job_details_taken_at)
       IS DISTINCT FROM
       (OLD.service_code, OLD.variant_code, OLD.risk_tier_code, OLD.recipient_first_name, OLD.customer_notes,
        OLD.job_details_taken_at) THEN
        RAISE EXCEPTION 'agreement %: the job-details snapshot never changes', OLD.id
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER agreements_keep_job_details
    BEFORE UPDATE ON agreements
    FOR EACH ROW EXECUTE FUNCTION scheduling_agreements_keep_job_details();
