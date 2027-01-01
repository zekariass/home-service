-- The support module's safeguarding records, slice 2 (Plan P1.S1; support.yaml, FIRST-VISIT REVIEWS,
-- RE-VERIFICATION LAPSES): first-visit reviews, the overdue-review block (Q7) and the lapse reminder
-- (owner decision 2027-01-01). The per-market values are set by the market migrations that follow.

-- Q7 (owner, 2026-12-31: "accept 3 and 24 hours, but block the next visit when a review is more than
-- 48 hours overdue"): hours after a review's due time from which an unreviewed first visit blocks the
-- provider's visits with the household. FIRST_VISIT_REVIEW items only; null counts as 0 (fail closed).
ALTER TABLE safeguarding_requirement_items
    ADD COLUMN review_overdue_block_hours integer CHECK (review_overdue_block_hours >= 0);
ALTER TABLE safeguarding_requirement_items
    ADD CONSTRAINT safeguarding_requirement_items_block_hours_kind
        CHECK (review_overdue_block_hours IS NULL OR kind = 'FIRST_VISIT_REVIEW');

-- Owner decision 2027-01-01: the provider is reminded this many days before a safeguarding check
-- lapses by time (ILLUSTRATIVE). Null: no reminder.
ALTER TABLE safeguarding_settings
    ADD COLUMN clearance_lapse_reminder_days integer CHECK (clearance_lapse_reminder_days >= 1);

-- First-visit reviews (support.yaml FIRST-VISIT REVIEWS; Design §12.4: "supervisor review, or a
-- check-in call, during the first visits"). One per ACCEPTED assignment of an enhanced-tier visit,
-- for the provider's first `reviewed_visit_count` visits with the household (the recipient customer,
-- Q5) in the category. IDs, codes and times only; notes are in safeguarding_staff_notes.
CREATE TABLE first_visit_reviews (
    id                  uuid        PRIMARY KEY,
    market_id           uuid        NOT NULL REFERENCES markets (id),
    assignment_id       uuid        NOT NULL,
    occurrence_id       uuid        NOT NULL,
    provider_id         uuid        NOT NULL,
    customer_id         uuid        NOT NULL,
    service_code        varchar(60) NOT NULL,
    category_code       varchar(60) NOT NULL,
    visit_number        integer     NOT NULL CHECK (visit_number >= 1),
    visit_starts_at     timestamptz NOT NULL,
    visit_ends_at       timestamptz NOT NULL,
    -- The visit's end plus review_due_hours_after_visit (Q7).
    due_by              timestamptz NOT NULL,
    -- due_by plus review_overdue_block_hours (Q7): while still PENDING from here, the provider is not
    -- cleared for the household in the category.
    blocks_from         timestamptz NOT NULL,
    status              varchar(20) NOT NULL
                        CHECK (status IN ('PENDING', 'AWAITING_APPROVAL', 'APPROVED', 'ESCALATED', 'CANCELLED')),
    method              varchar(20) CHECK (method IN ('SUPERVISOR_VISIT', 'CHECK_IN_CALL')),
    result              varchar(20) CHECK (result IN ('NO_CONCERNS', 'CONCERNS')),
    performed_at        timestamptz,
    performed_by        uuid,
    recorded_by         uuid,
    recorded_at         timestamptz,
    -- The officer's latest decision; cleared when a new finding is recorded after a RETURN.
    decision            varchar(10) CHECK (decision IN ('APPROVE', 'RETURN', 'ESCALATE')),
    decided_by          uuid,
    decided_at          timestamptz,
    cancellation_reason varchar(20) CHECK (cancellation_reason IN ('OCCURRENCE_ENDED', 'ASSIGNMENT_ENDED')),
    cancelled_at        timestamptz,
    version             bigint      NOT NULL,
    created_at          timestamptz NOT NULL,
    updated_at          timestamptz NOT NULL,
    CONSTRAINT first_visit_reviews_times CHECK (visit_ends_at > visit_starts_at AND blocks_from >= due_by),
    CONSTRAINT first_visit_reviews_finding_complete CHECK (
        (result IS NULL) = (method IS NULL) AND (result IS NULL) = (performed_at IS NULL)
        AND (result IS NULL) = (performed_by IS NULL) AND (result IS NULL) = (recorded_by IS NULL)
        AND (result IS NULL) = (recorded_at IS NULL)),
    CONSTRAINT first_visit_reviews_assignment_key UNIQUE (market_id, assignment_id)
);

-- visit_number is the visit's place among the provider's reviewed visits with the household in the
-- category when its review was created, counted by visit start (Q7(c)); a visit accepted later but
-- earlier in time gets a review too, so numbers may repeat. The creation takes a lock per provider,
-- household and category.
CREATE INDEX first_visit_reviews_household ON first_visit_reviews (market_id, customer_id, category_code, provider_id);
CREATE INDEX first_visit_reviews_open ON first_visit_reviews (market_id, status, due_by);
-- Q8: a CONCERNS finding the officer has not approved (waiting, returned or escalated) holds the
-- provider back from new enhanced-tier work.
CREATE INDEX first_visit_reviews_concerns ON first_visit_reviews (market_id, provider_id)
    WHERE result = 'CONCERNS' AND status IN ('AWAITING_APPROVAL', 'PENDING', 'ESCALATED');
