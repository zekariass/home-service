-- Staffing records, team slots and assignments (Plan P1.C1, part C1b; contracts/openapi/modules/
-- assignment.yaml, RECORDS AND MODULE OWNERSHIP, STATUS DOMAINS, TEAM SLOTS, CONCURRENCY, JOB OFFERS,
-- PAY SHOWN UP FRONT, OVERRIDES AND MAKER-CHECKER, OFFLINE AND RETRIES; Design §4.3, §7.5, §8.1, §8.5,
-- §8.6, §15.5).
--
-- The occurrence, agreement and provider IDs are opaque here: those records are the scheduling and
-- provider modules', read through their published services, never by a foreign key.

-- The staffing record of one occurrence, with the occurrence's ID as its own (so the record's LEAD
-- slot can be named before it is stored, below). Stored by the first
-- staff write on the occurrence (until then a read answers the default record: one OPEN LEAD slot,
-- lock version 0). `version` is the record's lockVersion: it changes with every change of its slots
-- or of any of its assignments.
CREATE TABLE assignment_staffing_records (
    id           uuid        PRIMARY KEY,
    market_id    uuid        NOT NULL REFERENCES markets (id),
    agreement_id uuid        NOT NULL,
    version      bigint      NOT NULL,
    created_at   timestamptz NOT NULL,
    updated_at   timestamptz NOT NULL,
    UNIQUE (id, market_id)
);

-- The team slots of a staffing record (TEAM SLOTS): one LEAD and HELPERs, in `position` order. The
-- LEAD slot a record starts with has the occurrence's ID as its own, so the default record a read
-- answers before the record is stored names the slot the first write creates. A
-- removed slot keeps its row (`removed_at`), so the assignments it had keep their slot. A slot's
-- status is derived from its assignments and never stored.
CREATE TABLE assignment_staffing_slots (
    id            uuid        PRIMARY KEY,
    market_id     uuid        NOT NULL REFERENCES markets (id),
    occurrence_id uuid        NOT NULL,
    role          varchar(16) NOT NULL CHECK (role IN ('LEAD', 'HELPER')),
    skill_code    varchar(64),
    position      integer     NOT NULL CHECK (position >= 0),
    removed_at    timestamptz,
    created_at    timestamptz NOT NULL,
    updated_at    timestamptz NOT NULL,
    UNIQUE (id, market_id),
    FOREIGN KEY (occurrence_id, market_id) REFERENCES assignment_staffing_records (id, market_id)
);

CREATE UNIQUE INDEX assignment_staffing_slots_one_lead ON assignment_staffing_slots (occurrence_id)
    WHERE role = 'LEAD' AND removed_at IS NULL;

CREATE INDEX assignment_staffing_slots_occurrence ON assignment_staffing_slots (market_id, occurrence_id);

-- One provider on one slot of one occurrence (STATUS DOMAINS "Assignment"). Codes only in the
-- reason columns; `note` and `override_note` are staff free text, kept here where they can be
-- erased, never in the AuditLog or StatusHistory, never shown to the provider.
-- mode                      what staff asked for (IDENTIFY_CANDIDATE, OFFER, RECORD_ACCEPTANCE).
-- offered_at, window_opens_at, respond_by   the offer and its response window (JOB OFFERS).
-- hold_id, commitment_id    the provider time block of the pending assignment, and of the accepted one.
-- response_*                the provider's answer, how it came and who recorded it.
-- pay_*                     the pay shown, evaluated once when the assignment is created (Q9);
--                           its lines are in assignment_pay_lines.
-- override_*, approval_id   the override, the flags it covers and its maker-checker approval.
-- approximate_distance_km   the distance from the provider's search point to the service
--                           address, rounded up to whole kilometres once, when created (JOB OFFERS).
CREATE TABLE assignments (
    id                       uuid         PRIMARY KEY,
    market_id                uuid         NOT NULL REFERENCES markets (id),
    occurrence_id            uuid         NOT NULL,
    slot_id                  uuid         NOT NULL,
    provider_id              uuid         NOT NULL,
    role                     varchar(16)  NOT NULL CHECK (role IN ('LEAD', 'HELPER')),
    status                   varchar(32)  NOT NULL CHECK (status IN ('CANDIDATE_IDENTIFIED', 'OFFERED',
                                 'AWAITING_RESPONSE', 'ACCEPTED', 'DECLINED', 'EXPIRED', 'CANCELLED', 'RELEASED')),
    mode                     varchar(32)  NOT NULL CHECK (mode IN ('IDENTIFY_CANDIDATE', 'OFFER', 'RECORD_ACCEPTANCE')),
    created_by               uuid,
    offered_at               timestamptz,
    window_opens_at          timestamptz,
    respond_by               timestamptz,
    sms_requested            boolean      NOT NULL,
    hold_id                  uuid,
    commitment_id            uuid,
    response                 varchar(16)  CHECK (response IN ('ACCEPTED', 'DECLINED', 'NO_RESPONSE')),
    response_channel         varchar(16)  CHECK (response_channel IN ('APP', 'PHONE', 'SMS', 'IN_PERSON')),
    responded_at             timestamptz,
    response_recorded_at     timestamptz,
    response_recorded_by     uuid,
    decline_reason_code      varchar(32),
    pay_total_amount         numeric(19, 4) NOT NULL,
    pay_total_currency       char(3)      NOT NULL REFERENCES currencies (code),
    pay_public_holiday       boolean      NOT NULL,
    pay_book_ref             varchar(200) NOT NULL,
    pay_book_hash            char(64)     NOT NULL,
    pay_evaluated_at         timestamptz  NOT NULL,
    override_reason_code     varchar(64),
    override_flags           varchar(200),
    override_recommended     boolean,
    override_rank            integer,
    override_note            varchar(500),
    override_requested_by    uuid,
    override_requested_at    timestamptz,
    approval_id              uuid,
    replaces_assignment_id   uuid,
    approximate_distance_km  integer      CHECK (approximate_distance_km >= 0),
    ended_at                 timestamptz,
    end_reason               varchar(32),
    staff_reason_code        varchar(32),
    withdrawal_reason_code   varchar(32),
    ended_by                 uuid,
    note                     varchar(500),
    version                  bigint       NOT NULL,
    created_at               timestamptz  NOT NULL,
    updated_at               timestamptz  NOT NULL,
    UNIQUE (id, market_id),
    FOREIGN KEY (occurrence_id, market_id) REFERENCES assignment_staffing_records (id, market_id),
    FOREIGN KEY (slot_id, market_id) REFERENCES assignment_staffing_slots (id, market_id),
    FOREIGN KEY (replaces_assignment_id, market_id) REFERENCES assignments (id, market_id),
    CONSTRAINT assignments_override CHECK ((override_reason_code IS NULL) = (override_requested_by IS NULL)),
    CONSTRAINT assignments_ended CHECK (
        (status IN ('DECLINED', 'EXPIRED', 'CANCELLED', 'RELEASED')) = (ended_at IS NOT NULL AND end_reason IS NOT NULL))
);

-- One slot: at most one pending assignment and one ACCEPTED assignment at a time, and one pending or
-- ACCEPTED assignment per occurrence and provider (CONCURRENCY, "One slot").
CREATE UNIQUE INDEX assignments_one_pending_per_slot ON assignments (slot_id)
    WHERE status IN ('CANDIDATE_IDENTIFIED', 'OFFERED', 'AWAITING_RESPONSE');
CREATE UNIQUE INDEX assignments_one_accepted_per_slot ON assignments (slot_id) WHERE status = 'ACCEPTED';
CREATE UNIQUE INDEX assignments_one_per_occurrence_provider ON assignments (occurrence_id, provider_id)
    WHERE status IN ('CANDIDATE_IDENTIFIED', 'OFFERED', 'AWAITING_RESPONSE', 'ACCEPTED');

CREATE INDEX assignments_occurrence ON assignments (market_id, occurrence_id);
CREATE INDEX assignments_provider ON assignments (market_id, provider_id, status);

-- The lines of the pay shown with an assignment, in the order the pay book gave them.
CREATE TABLE assignment_pay_lines (
    id              uuid           PRIMARY KEY,
    market_id       uuid           NOT NULL REFERENCES markets (id),
    assignment_id   uuid           NOT NULL,
    position        integer        NOT NULL CHECK (position >= 0),
    type            varchar(32)    NOT NULL,
    amount_amount   numeric(19, 4) NOT NULL,
    amount_currency char(3)        NOT NULL REFERENCES currencies (code),
    paid_minutes    integer        CHECK (paid_minutes >= 0),
    created_at      timestamptz    NOT NULL,
    UNIQUE (assignment_id, position),
    FOREIGN KEY (assignment_id, market_id) REFERENCES assignments (id, market_id)
);

-- Idempotency keys of staff creates and provider actions (OFFLINE AND RETRIES): the caller, the
-- operation and the key name one intended action; the fingerprint is an HMAC of the method, path and
-- body, never the body itself. Only the outcome is kept: the status code and the assignment of a
-- success, or the status, problem type, title and input-error codes (JSON pointers and codes, no
-- values) of a refusal, never a response body. IN_PROGRESS while the first request runs, under
-- `attempt`: a request that left its key IN_PROGRESS longer than the lease is taken over by its
-- retry with a new attempt, and the old attempt can then no longer complete it.
CREATE TABLE assignment_idempotency_keys (
    id              uuid         PRIMARY KEY,
    market_id       uuid         NOT NULL REFERENCES markets (id),
    caller_id       uuid         NOT NULL,
    operation       varchar(64)  NOT NULL,
    idempotency_key varchar(64)  NOT NULL,
    fingerprint     char(64)     NOT NULL,
    state           varchar(16)  NOT NULL CHECK (state IN ('IN_PROGRESS', 'DONE')),
    attempt         uuid         NOT NULL,
    response_status integer,
    assignment_id   uuid,
    problem_type    varchar(200),
    problem_title   varchar(200),
    problem_errors  jsonb,
    expires_at      timestamptz  NOT NULL,
    created_at      timestamptz  NOT NULL,
    updated_at      timestamptz  NOT NULL,
    UNIQUE (market_id, caller_id, operation, idempotency_key),
    CONSTRAINT assignment_idempotency_keys_done CHECK ((state = 'DONE') = (response_status IS NOT NULL)),
    CONSTRAINT assignment_idempotency_keys_outcome CHECK (
        state = 'IN_PROGRESS'
        OR (response_status < 300 AND assignment_id IS NOT NULL AND problem_type IS NULL)
        OR (response_status >= 400 AND assignment_id IS NULL AND problem_type IS NOT NULL))
);

-- The purge of expired keys reads by market and expiry.
CREATE INDEX assignment_idempotency_keys_expiry ON assignment_idempotency_keys (market_id, expires_at);
