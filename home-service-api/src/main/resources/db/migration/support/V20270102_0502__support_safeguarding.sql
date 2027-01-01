-- The support module's safeguarding records (Plan P1.S1, slice 1; support.yaml, SAFEGUARDING
-- REQUIREMENTS, MEET-AND-GREET, STAFF NOTES, ACCESS LOG): the market's requirement sets per risk
-- tier, meet-and-greets, safeguarding staff notes, and the access log of sensitive household
-- details. First-visit reviews are P1.S1-2's.

-- One row per market: the configuration version and the settings that are not requirement items.
-- A market without a row has no safeguarding configuration: nobody is cleared (fail closed).
CREATE TABLE safeguarding_settings (
    id                                        uuid         PRIMARY KEY,
    market_id                                 uuid         NOT NULL UNIQUE REFERENCES markets (id),
    -- Named in every clearance (SafeguardingRequirements.version).
    requirements_version                      integer      NOT NULL CHECK (requirements_version >= 1),
    -- OPEN-QUESTION (P1.S0-C, Q10): null means kept, nothing deletes entries.
    access_log_retention_months               integer      CHECK (access_log_retention_months >= 1),
    access_log_retention_illustrative         boolean      NOT NULL,
    -- The service categories whose placements need their first meet-and-greet of a provider with a
    -- household held IN_PERSON (owner, 2026-12-31, register S0-C Q6: "the first meet-and-greet for a
    -- childcare placement should be in person"). Catalogue category codes, configuration.
    in_person_first_placement_category_codes varchar(60)[] NOT NULL,
    illustrative                              boolean      NOT NULL,
    version                                   bigint       NOT NULL,
    created_at                                timestamptz  NOT NULL,
    updated_at                                timestamptz  NOT NULL
);

-- A requirement set: of a risk tier, or of one service (an override, which replaces its tier's set).
-- A tier without a set is never cleared (fail closed); an empty set clears everyone.
CREATE TABLE safeguarding_requirement_sets (
    id             uuid        PRIMARY KEY,
    market_id      uuid        NOT NULL REFERENCES markets (id),
    risk_tier_code varchar(60),
    service_code   varchar(60),
    illustrative   boolean     NOT NULL,
    version        bigint      NOT NULL,
    created_at     timestamptz NOT NULL,
    updated_at     timestamptz NOT NULL,
    CONSTRAINT safeguarding_requirement_sets_one_owner CHECK ((risk_tier_code IS NULL) <> (service_code IS NULL)),
    CONSTRAINT safeguarding_requirement_sets_tier_key UNIQUE (market_id, risk_tier_code),
    CONSTRAINT safeguarding_requirement_sets_service_key UNIQUE (market_id, service_code),
    CONSTRAINT safeguarding_requirement_sets_id_market_id_key UNIQUE (id, market_id)
);

-- One item of a set. The kind is a mechanism the module checks; what it checks is configuration.
CREATE TABLE safeguarding_requirement_items (
    id                           uuid        PRIMARY KEY,
    market_id                    uuid        NOT NULL REFERENCES markets (id),
    set_id                       uuid        NOT NULL,
    code                         varchar(60) NOT NULL CHECK (code ~ '^[a-z][a-z0-9]*(-[a-z0-9]+)*$'),
    kind                         varchar(20) NOT NULL
                                 CHECK (kind IN ('PROVIDER_CHECK', 'TRAINING_MODULE', 'MEET_AND_GREET', 'FIRST_VISIT_REVIEW')),
    -- PROVIDER_CHECK: the provider module's RecordableStage.
    provider_stage               varchar(40),
    -- TRAINING_MODULE: the training module's code.
    training_module_code         varchar(60),
    -- OPEN-QUESTION (P1.S0-C, Q3): the re-verification interval; null means none here.
    reverify_after_months        integer     CHECK (reverify_after_months >= 1),
    -- FIRST_VISIT_REVIEW (P1.S1-2): how many first visits, and hours after the visit it is due.
    reviewed_visit_count         integer     CHECK (reviewed_visit_count >= 1),
    review_due_hours_after_visit integer     CHECK (review_due_hours_after_visit >= 1),
    sort_order                   integer     NOT NULL,
    illustrative                 boolean     NOT NULL,
    version                      bigint      NOT NULL,
    created_at                   timestamptz NOT NULL,
    updated_at                   timestamptz NOT NULL,
    CONSTRAINT safeguarding_requirement_items_set_fkey FOREIGN KEY (set_id, market_id)
        REFERENCES safeguarding_requirement_sets (id, market_id),
    CONSTRAINT safeguarding_requirement_items_code_key UNIQUE (set_id, code),
    CONSTRAINT safeguarding_requirement_items_kind_fields CHECK (
        (kind = 'PROVIDER_CHECK' AND provider_stage IS NOT NULL AND training_module_code IS NULL
            AND reviewed_visit_count IS NULL AND review_due_hours_after_visit IS NULL)
        OR (kind = 'TRAINING_MODULE' AND training_module_code IS NOT NULL AND provider_stage IS NULL
            AND reviewed_visit_count IS NULL AND review_due_hours_after_visit IS NULL)
        OR (kind = 'MEET_AND_GREET' AND provider_stage IS NULL AND training_module_code IS NULL
            AND reviewed_visit_count IS NULL AND review_due_hours_after_visit IS NULL)
        OR (kind = 'FIRST_VISIT_REVIEW' AND provider_stage IS NULL AND training_module_code IS NULL
            AND reverify_after_months IS NULL AND reviewed_visit_count IS NOT NULL
            AND review_due_hours_after_visit IS NOT NULL))
);

-- Safeguarding staff notes (support.yaml, STAFF NOTES): free text staff give with an action, kept
-- apart from the record's history so it can be erased. Never logged, never in StatusHistory, the
-- AuditLog or the access log, which record only that a note was given.
-- OPEN-QUESTION (P1.S0-C, Q13): how long notes are kept and who may erase them. Placeholder: kept.
CREATE TABLE safeguarding_staff_notes (
    id          uuid          PRIMARY KEY,
    market_id   uuid          NOT NULL REFERENCES markets (id),
    record_type varchar(60)   NOT NULL,
    record_id   uuid          NOT NULL,
    kind        varchar(20)   NOT NULL
                CHECK (kind IN ('SCHEDULING', 'RESCHEDULING', 'OUTCOME', 'FINDING', 'DECISION', 'CANCELLATION', 'REVOCATION')),
    text        varchar(1000) NOT NULL CHECK (length(btrim(text)) >= 1),
    staff_id    uuid          NOT NULL,
    written_at  timestamptz   NOT NULL,
    version     bigint        NOT NULL,
    created_at  timestamptz   NOT NULL,
    updated_at  timestamptz   NOT NULL
);

CREATE INDEX safeguarding_staff_notes_record ON safeguarding_staff_notes (market_id, record_type, record_id, written_at);

-- Meet-and-greets (support.yaml, MEET-AND-GREET; Design §4.2 step 3, §12.4). The household is the
-- recipient customer of the request or agreement (Q5), per service category. IDs and codes only;
-- notes are in safeguarding_staff_notes, one per kind of action (RESCHEDULING may have several).
CREATE TABLE meet_and_greets (
    id                  uuid        PRIMARY KEY,
    market_id           uuid        NOT NULL REFERENCES markets (id),
    provider_id         uuid        NOT NULL,
    customer_id         uuid        NOT NULL,
    service_code        varchar(60) NOT NULL,
    category_code       varchar(60) NOT NULL,
    request_id          uuid,
    agreement_id        uuid,
    -- Whether its context is a placement (an agreement of kind PLACEMENT, or a request for one).
    for_placement       boolean     NOT NULL,
    status              varchar(20) NOT NULL
                        CHECK (status IN ('SCHEDULED', 'AWAITING_APPROVAL', 'APPROVED', 'NOT_SUITABLE', 'REJECTED',
                                          'CANCELLED', 'REVOKED', 'EXPIRED')),
    mode                varchar(10) NOT NULL CHECK (mode IN ('IN_PERSON', 'VIDEO')),
    scheduled_start     timestamptz NOT NULL,
    scheduled_end       timestamptz NOT NULL,
    scheduled_by        uuid        NOT NULL,
    scheduled_at        timestamptz NOT NULL,
    -- Idempotency-Key of the scheduling request, scoped to the staff user, with a SHA-256 fingerprint
    -- of its fields (never the note).
    idempotency_key     varchar(64) NOT NULL,
    request_fingerprint varchar(64) NOT NULL CHECK (request_fingerprint ~ '^[0-9a-f]{64}$'),
    result              varchar(20) CHECK (result IN ('SUITABLE', 'NOT_SUITABLE')),
    held_at             timestamptz,
    conducted_by        uuid,
    recorded_by         uuid,
    recorded_at         timestamptz,
    decision            varchar(10) CHECK (decision IN ('APPROVE', 'REJECT')),
    decided_by          uuid,
    decided_at          timestamptz,
    cancellation_reason varchar(30)
                        CHECK (cancellation_reason IN ('PROVIDER_UNAVAILABLE', 'HOUSEHOLD_UNAVAILABLE', 'NO_SHOW_PROVIDER',
                                                       'NO_SHOW_HOUSEHOLD', 'NO_LONGER_NEEDED', 'SYSTEM_CONTEXT_ENDED', 'OTHER')),
    cancelled_by        uuid,
    cancelled_at        timestamptz,
    revocation_reason   varchar(30)
                        CHECK (revocation_reason IN ('SAFEGUARDING_CONCERN', 'FIRST_VISIT_REVIEW_ESCALATED',
                                                     'RECORDED_IN_ERROR', 'OTHER')),
    revoked_by          uuid,
    revoked_at          timestamptz,
    version             bigint      NOT NULL,
    created_at          timestamptz NOT NULL,
    updated_at          timestamptz NOT NULL,
    CONSTRAINT meet_and_greets_one_context CHECK ((request_id IS NULL) <> (agreement_id IS NULL)),
    CONSTRAINT meet_and_greets_times CHECK (scheduled_end > scheduled_start),
    CONSTRAINT meet_and_greets_outcome_complete CHECK (
        (result IS NULL) = (held_at IS NULL) AND (result IS NULL) = (conducted_by IS NULL)
        AND (result IS NULL) = (recorded_by IS NULL) AND (result IS NULL) = (recorded_at IS NULL)),
    -- Separation of duties (Q6(a)): the officer who decides never recorded or conducted it.
    CONSTRAINT meet_and_greets_decider_apart CHECK (
        decided_by IS NULL OR (decided_by <> recorded_by AND decided_by <> conducted_by)),
    CONSTRAINT meet_and_greets_idempotency_key UNIQUE (market_id, scheduled_by, idempotency_key)
);

-- One open (SCHEDULED or AWAITING_APPROVAL) and one APPROVED meet-and-greet per provider, household
-- and category (support.yaml: 409 safeguarding-state-conflict).
CREATE UNIQUE INDEX meet_and_greets_one_open
    ON meet_and_greets (market_id, provider_id, customer_id, category_code)
    WHERE status IN ('SCHEDULED', 'AWAITING_APPROVAL');
CREATE UNIQUE INDEX meet_and_greets_one_approved
    ON meet_and_greets (market_id, provider_id, customer_id, category_code)
    WHERE status = 'APPROVED';
CREATE INDEX meet_and_greets_household ON meet_and_greets (market_id, customer_id, category_code, provider_id);
CREATE INDEX meet_and_greets_provider ON meet_and_greets (market_id, provider_id, scheduled_start);

-- The access log of sensitive household details (support.yaml, ACCESS LOG; Design §12.2): who saw
-- which household's child or elderly details, when, in which record and sections, and why. Never the
-- details themselves. Append-only: the database rejects UPDATE, DELETE and TRUNCATE.
-- OPEN-QUESTION (P1.S0-C, Q10): retention. Placeholder: kept, nothing deletes entries; a retention
-- job, once the owner sets a period, is a reviewed migration that allows its own DELETE.
CREATE TABLE sensitive_details_accesses (
    id                  uuid         PRIMARY KEY,
    market_id           uuid         NOT NULL REFERENCES markets (id),
    occurred_at         timestamptz  NOT NULL,
    accessor_type       varchar(10)  NOT NULL CHECK (accessor_type IN ('STAFF', 'PROVIDER')),
    accessor_id         uuid         NOT NULL,
    basis_kind          varchar(20)  NOT NULL CHECK (basis_kind IN ('STAFF_PERMISSION', 'ASSIGNED_PROVIDER')),
    basis_permission    varchar(80),
    basis_assignment_id uuid,
    customer_id         uuid         NOT NULL,
    record_type         varchar(60)  NOT NULL,
    record_id           uuid         NOT NULL,
    sections            varchar(60)[] NOT NULL CHECK (cardinality(sections) >= 1),
    classification      varchar(20)  NOT NULL CHECK (classification = 'CHILD_OR_ELDERLY'),
    purpose             varchar(60)  NOT NULL,
    operation_id        varchar(100) NOT NULL,
    outcome             varchar(10)  NOT NULL CHECK (outcome IN ('GRANTED', 'DENIED')),
    correlation_id      varchar(64)  NOT NULL,
    version             bigint       NOT NULL,
    created_at          timestamptz  NOT NULL,
    updated_at          timestamptz  NOT NULL,
    CONSTRAINT sensitive_details_accesses_basis CHECK (
        (basis_kind = 'STAFF_PERMISSION' AND basis_permission IS NOT NULL AND basis_assignment_id IS NULL)
        OR (basis_kind = 'ASSIGNED_PROVIDER' AND basis_assignment_id IS NOT NULL AND basis_permission IS NULL))
);

CREATE INDEX sensitive_details_accesses_time ON sensitive_details_accesses (market_id, occurred_at DESC, id DESC);
CREATE INDEX sensitive_details_accesses_household ON sensitive_details_accesses (market_id, customer_id, occurred_at DESC);

CREATE FUNCTION support_reject_change() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION '% is append-only: % is not allowed', TG_TABLE_NAME, TG_OP
        USING ERRCODE = 'restrict_violation';
END;
$$;

CREATE TRIGGER sensitive_details_accesses_append_only
    BEFORE UPDATE OR DELETE ON sensitive_details_accesses
    FOR EACH ROW EXECUTE FUNCTION support_reject_change();

CREATE TRIGGER sensitive_details_accesses_no_truncate
    BEFORE TRUNCATE ON sensitive_details_accesses
    FOR EACH STATEMENT EXECUTE FUNCTION support_reject_change();
