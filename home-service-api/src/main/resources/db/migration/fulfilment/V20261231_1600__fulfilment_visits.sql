-- Visit records, check-ins, wrong check-in code attempts, GPS fixes, attendance, visit alerts, staff
-- notes and the Idempotency-Keys of provider actions (Plan P1.E1a; contracts/openapi/modules/
-- fulfilment.yaml, MODULE OWNERSHIP, CHECK-IN CODE, GPS FIXES, OFFLINE AND RETRIES, CONCURRENCY,
-- LATE CHECK-IN AND NO-SHOW ALERTS, AUDIT AND NOTES; Design §6.5, §8.3, §8.5, §12.2, §15.5).
--
-- The occurrence, agreement, provider, assignment and staff IDs are opaque here: those records are
-- the scheduling, provider, assignment and identity modules', read through their published services,
-- never by a foreign key. The occurrence's status is scheduling's; nothing here copies it.

-- One visit record per occurrence, created when the occurrence first becomes PROVIDER_CONFIRMED.
-- code_seed: 32 random bytes from which the check-in code and the QR value are derived with a keyed
--   HMAC (fulfilment's check-in code key, a deployment secret). Neither the code nor the QR value is
--   stored, so the table alone never reveals them.
-- wrong_code_attempts, code_locked_until, code_disabled: the visit's wrong code and QR attempts in
--   total, its current lock and its total cap (CHECK-IN CODE, limits).
-- departed_*, started_*, completed_*: when the server accepted each step (or the time staff recorded),
--   the device's time of the action (a claim), and the staff user who recorded it for the provider.
-- note_for_customer: the provider's completion note. Free text, erasable, never logged or audited.
-- version: the visit's lockVersion; it changes with every change of the visit and, through
--   listeners, with every status change of the occurrence and every change of its team.
CREATE TABLE fulfilment_visits (
    id                     uuid        PRIMARY KEY,
    market_id              uuid        NOT NULL REFERENCES markets (id),
    occurrence_id          uuid        NOT NULL,
    agreement_id           uuid        NOT NULL,
    code_seed              bytea       NOT NULL CHECK (octet_length(code_seed) = 32),
    wrong_code_attempts    integer     NOT NULL CHECK (wrong_code_attempts >= 0),
    code_locked_until      timestamptz,
    code_disabled          boolean     NOT NULL,
    departed_at            timestamptz,
    departed_recorded_at   timestamptz,
    departed_by_staff_id   uuid,
    started_at             timestamptz,
    started_recorded_at    timestamptz,
    started_by_staff_id    uuid,
    completed_at           timestamptz,
    completed_recorded_at  timestamptz,
    completed_by_staff_id  uuid,
    note_for_customer      varchar(500),
    version                bigint      NOT NULL,
    created_at             timestamptz NOT NULL,
    updated_at             timestamptz NOT NULL,
    UNIQUE (occurrence_id),
    UNIQUE (id, market_id)
);

-- The visit's accepted check-in: at most one per visit (CONCURRENCY: of two concurrent check-ins
-- exactly one is accepted). Its verification (VERIFIED, PENDING_VERIFICATION, REJECTED) is a status
-- domain of its own, with StatusHistory. gps_fix_id and gps_reason for a GPS check-in;
-- recorded_by_staff_id and confirmed_through for one staff recorded (method OPERATIONS). note: the
-- staff note of the recording or the decision, free text, erasable, never logged or audited.
CREATE TABLE fulfilment_check_ins (
    id                   uuid        PRIMARY KEY,
    market_id            uuid        NOT NULL REFERENCES markets (id),
    visit_id             uuid        NOT NULL,
    method               varchar(16) NOT NULL CHECK (method IN ('CODE', 'QR', 'GPS', 'OPERATIONS')),
    verification         varchar(32) NOT NULL CHECK (verification IN ('VERIFIED', 'PENDING_VERIFICATION',
                             'REJECTED')),
    checked_in_at        timestamptz NOT NULL,
    recorded_at          timestamptz,
    late                 boolean     NOT NULL,
    provider_id          uuid,
    recorded_by_staff_id uuid,
    confirmed_through    varchar(32) CHECK (confirmed_through IN ('CALL_WITH_CUSTOMER', 'CALL_WITH_PROVIDER',
                             'SUPERVISOR_ON_SITE', 'OTHER')),
    gps_fix_id           uuid,
    gps_reason           varchar(32) CHECK (gps_reason IN ('CUSTOMER_CANNOT_SHOW_CODE', 'CUSTOMER_NOT_PRESENT',
                             'CODE_LOCKED', 'NO_NETWORK', 'OTHER')),
    decided_by_staff_id  uuid,
    decided_at           timestamptz,
    note                 varchar(500),
    version              bigint      NOT NULL,
    created_at           timestamptz NOT NULL,
    updated_at           timestamptz NOT NULL,
    UNIQUE (visit_id),
    UNIQUE (id, market_id),
    FOREIGN KEY (visit_id, market_id) REFERENCES fulfilment_visits (id, market_id),
    CONSTRAINT fulfilment_check_ins_operations CHECK ((method = 'OPERATIONS') = (recorded_by_staff_id IS NOT NULL)),
    CONSTRAINT fulfilment_check_ins_gps CHECK ((method = 'GPS') = (gps_fix_id IS NOT NULL))
);

-- Wrong check-in code and QR attempts, one row per failed comparison (never the value tried), for the
-- visit's rolling lock and the provider's hourly limit (CHECK-IN CODE, limits).
CREATE TABLE fulfilment_check_in_attempts (
    id           uuid        PRIMARY KEY,
    market_id    uuid        NOT NULL REFERENCES markets (id),
    visit_id     uuid        NOT NULL,
    provider_id  uuid        NOT NULL,
    method       varchar(16) NOT NULL CHECK (method IN ('CODE', 'QR')),
    attempted_at timestamptz NOT NULL,
    created_at   timestamptz NOT NULL,
    FOREIGN KEY (visit_id, market_id) REFERENCES fulfilment_visits (id, market_id)
);

CREATE INDEX fulfilment_check_in_attempts_visit ON fulfilment_check_in_attempts (market_id, visit_id, attempted_at);
CREATE INDEX fulfilment_check_in_attempts_provider ON fulfilment_check_in_attempts (market_id, provider_id,
    attempted_at);

-- GPS fixes (GPS FIXES; personal data). The coordinates are rounded by the server to the market's
-- `gps-coordinate-decimal-places` before they are stored, and deleted (set null, purged_at set) by
-- the timer `fulfilment.gps-fix-purge` at retained_until; the distance from the service address's map
-- pin, the accuracy and the times stay as evidence.
CREATE TABLE fulfilment_gps_fixes (
    id              uuid         PRIMARY KEY,
    market_id       uuid         NOT NULL REFERENCES markets (id),
    visit_id        uuid         NOT NULL,
    source          varchar(32)  NOT NULL CHECK (source IN ('CHECK_IN', 'NO_ACCESS_REPORT')),
    latitude        numeric(9, 6) CHECK (latitude BETWEEN -90 AND 90),
    longitude       numeric(10, 6) CHECK (longitude BETWEEN -180 AND 180),
    distance_meters integer      NOT NULL CHECK (distance_meters >= 0),
    accuracy_meters integer      NOT NULL CHECK (accuracy_meters >= 0),
    fixed_at        timestamptz  NOT NULL,
    received_at     timestamptz  NOT NULL,
    delayed         boolean      NOT NULL,
    retained_until  timestamptz  NOT NULL,
    purged_at       timestamptz,
    version         bigint       NOT NULL,
    created_at      timestamptz  NOT NULL,
    updated_at      timestamptz  NOT NULL,
    UNIQUE (id, market_id),
    FOREIGN KEY (visit_id, market_id) REFERENCES fulfilment_visits (id, market_id),
    CONSTRAINT fulfilment_gps_fixes_purged CHECK ((purged_at IS NULL) = (latitude IS NOT NULL AND longitude IS NOT NULL))
);

CREATE INDEX fulfilment_gps_fixes_visit ON fulfilment_gps_fixes (market_id, visit_id);

-- The team's attendance (Q17): the lead and the helpers the lead or staff listed as present at
-- check-in. An assignment without a row is NOT_RECORDED.
CREATE TABLE fulfilment_attendance (
    id            uuid        PRIMARY KEY,
    market_id     uuid        NOT NULL REFERENCES markets (id),
    visit_id      uuid        NOT NULL,
    assignment_id uuid        NOT NULL,
    recorded_at   timestamptz NOT NULL,
    created_at    timestamptz NOT NULL,
    UNIQUE (visit_id, assignment_id),
    FOREIGN KEY (visit_id, market_id) REFERENCES fulfilment_visits (id, market_id)
);

-- Visit alerts for operations (LATE CHECK-IN AND NO-SHOW ALERTS, CHECK-IN CODE), each a status domain
-- of its own (OPEN, ACKNOWLEDGED, RESOLVED) with StatusHistory. At most one alert of each kind is
-- unresolved per visit. note: the resolving note, free text, erasable, never logged or audited.
CREATE TABLE fulfilment_visit_alerts (
    id                  uuid        PRIMARY KEY,
    market_id           uuid        NOT NULL REFERENCES markets (id),
    visit_id            uuid        NOT NULL,
    occurrence_id       uuid        NOT NULL,
    kind                varchar(32) NOT NULL CHECK (kind IN ('LATE_CHECK_IN', 'CHECK_IN_NEEDS_VERIFICATION',
                            'CHECK_IN_CODE_LOCKED', 'CHECK_IN_CODE_DISABLED', 'PROVIDER_CODE_LIMIT_REACHED',
                            'CHECK_IN_AFTER_WRONG_CODES', 'NO_ACCESS_REPORTED', 'NO_ACCESS_CHARGE_UNDECIDED')),
    status              varchar(16) NOT NULL CHECK (status IN ('OPEN', 'ACKNOWLEDGED', 'RESOLVED')),
    raised_at           timestamptz NOT NULL,
    acknowledged_at     timestamptz,
    acknowledged_by     uuid,
    resolved_at         timestamptz,
    resolved_by         uuid,
    outcome             varchar(32) CHECK (outcome IN ('CHECKED_IN_LATE', 'CHECK_IN_VERIFIED', 'CHECK_IN_REJECTED',
                            'NO_ACCESS_CONFIRMED', 'NO_ACCESS_REJECTED', 'NO_ACCESS_WITHDRAWN', 'MARKED_MISSED',
                            'OCCURRENCE_CLOSED', 'REPLACEMENT_ARRANGED', 'PROVIDER_ON_THE_WAY',
                            'CUSTOMER_CONTACTED', 'FINANCE_REVIEWED', 'OTHER')),
    note                varchar(500),
    version             bigint      NOT NULL,
    created_at          timestamptz NOT NULL,
    updated_at          timestamptz NOT NULL,
    UNIQUE (id, market_id),
    FOREIGN KEY (visit_id, market_id) REFERENCES fulfilment_visits (id, market_id),
    CONSTRAINT fulfilment_visit_alerts_resolved CHECK ((status = 'RESOLVED') = (resolved_at IS NOT NULL AND outcome IS NOT NULL))
);

CREATE UNIQUE INDEX fulfilment_visit_alerts_one_unresolved_per_kind ON fulfilment_visit_alerts (visit_id, kind)
    WHERE status <> 'RESOLVED';
CREATE INDEX fulfilment_visit_alerts_visit ON fulfilment_visit_alerts (market_id, visit_id);

-- Staff notes of the visit's steps (AUDIT AND NOTES): the AuditLog entry names the note's ID, never
-- its text. Free text, erasable, never logged.
CREATE TABLE fulfilment_visit_notes (
    id            uuid        PRIMARY KEY,
    market_id     uuid        NOT NULL REFERENCES markets (id),
    visit_id      uuid        NOT NULL,
    action        varchar(64) NOT NULL,
    staff_user_id uuid        NOT NULL,
    note          varchar(500) NOT NULL,
    created_at    timestamptz NOT NULL,
    FOREIGN KEY (visit_id, market_id) REFERENCES fulfilment_visits (id, market_id)
);

CREATE INDEX fulfilment_visit_notes_visit ON fulfilment_visit_notes (market_id, visit_id);

-- Idempotency-Keys of provider actions (OFFLINE AND RETRIES): as assignment's
-- (assignment_idempotency_keys), with the occurrence of a success. The fingerprint is an HMAC of the
-- method, path and body, never the body, which can hold a check-in code or a GPS fix. Only the
-- outcome is kept: the status, the problem type and title and the input-error codes, never a body.
CREATE TABLE fulfilment_idempotency_keys (
    id              uuid         PRIMARY KEY,
    market_id       uuid         NOT NULL REFERENCES markets (id),
    caller_id       uuid         NOT NULL,
    operation       varchar(64)  NOT NULL,
    idempotency_key varchar(64)  NOT NULL,
    fingerprint     char(64)     NOT NULL,
    state           varchar(16)  NOT NULL CHECK (state IN ('IN_PROGRESS', 'DONE')),
    attempt         uuid         NOT NULL,
    response_status integer,
    occurrence_id   uuid,
    problem_type    varchar(200),
    problem_title   varchar(200),
    problem_errors  jsonb,
    expires_at      timestamptz  NOT NULL,
    created_at      timestamptz  NOT NULL,
    updated_at      timestamptz  NOT NULL,
    UNIQUE (market_id, caller_id, operation, idempotency_key),
    CONSTRAINT fulfilment_idempotency_keys_done CHECK ((state = 'DONE') = (response_status IS NOT NULL)),
    CONSTRAINT fulfilment_idempotency_keys_outcome CHECK (
        state = 'IN_PROGRESS'
        OR (response_status < 300 AND occurrence_id IS NOT NULL AND problem_type IS NULL)
        OR (response_status >= 400 AND occurrence_id IS NULL AND problem_type IS NOT NULL))
);

CREATE INDEX fulfilment_idempotency_keys_expiry ON fulfilment_idempotency_keys (market_id, expires_at);
