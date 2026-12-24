-- Agreements, schedules, occurrences and change requests (Plan P0.25; Design §4.3, §8.5, §15.7).
--
-- Every table is market-scoped: market_id plus the BaseEntity columns (id, version, created_at,
-- updated_at). Rows that belong to an agreement belong to the agreement's market, and rows that
-- point at a schedule or an occurrence point at one of the same agreement: the composite foreign
-- keys below enforce both (P0.13's pattern). agreement_policies and occurrence_locks are value
-- collections of their owner row (JPA element collections): no market_id of their own, read and
-- written only through their owner.
--
-- Instants are timestamptz (UTC) with the IANA time zone of the service location next to them
-- (Design §15.5). The schedule rule is local by nature (weekdays, a date range and a local start
-- time); occurrences store the instants worked out from it in that zone.
--
-- Status columns hold the state of a P0.11 transition table; every change goes through the table
-- and is recorded in status_history, so no CHECK here repeats which transitions are allowed.

CREATE TABLE agreements (
    id                    uuid          PRIMARY KEY,
    market_id             uuid          NOT NULL REFERENCES markets (id),
    -- Customer-facing reference, for example PL-7K3M-9QXC (prefix by kind).
    reference             varchar(16)   NOT NULL,
    kind                  varchar(20)   NOT NULL
        CHECK (kind IN ('ONE_TIME_ORDER', 'RECURRING_PLAN', 'PLACEMENT')),
    status                varchar(20)   NOT NULL
        CHECK (status IN ('AWAITING_PAYMENT', 'ACTIVE', 'TRIAL', 'PAUSED', 'NOTICE_PERIOD', 'COMPLETED',
                          'CANCELLED')),
    -- The accepted offer (booking module) and its version. One agreement per offer: creating it
    -- again from the same offer returns the first one.
    offer_id              uuid          NOT NULL,
    offer_version         integer       NOT NULL CHECK (offer_version > 0),
    -- The parties (Design §4.3). Customer and business-account IDs from the customer module; no
    -- foreign keys until those tables exist.
    payer_customer_id     uuid          NOT NULL,
    recipient_customer_id uuid          NOT NULL,
    business_account_id   uuid,
    -- The key the agreement's policies are configured under (the service variant's code).
    policy_key            varchar(200)  NOT NULL,
    -- IANA time zone of the service location.
    time_zone             text          NOT NULL,
    -- What generation does with a slot on a public holiday: KEEP, SKIP or MOVE_TO_NEXT_FREE_DAY.
    holiday_rule          varchar(30)   NOT NULL
        CHECK (holiday_rule IN ('KEEP', 'SKIP', 'MOVE_TO_NEXT_FREE_DAY')),
    -- The agreed price: of one occurrence for one-time orders and recurring plans, of one month for
    -- placements (Design §4). From the accepted offer until P0.23's price snapshots exist.
    agreed_price_amount   numeric(19,4) NOT NULL CHECK (agreed_price_amount >= 0),
    agreed_price_currency char(3)       NOT NULL REFERENCES currencies (code),
    -- Rolling generation (Design §15.7): occurrences exist up to generated_until; the next run is due
    -- at next_generation_at (NULL when the schedule has no more slots), and generation_number counts
    -- the runs, naming each run's timer.
    generated_until       timestamptz,
    next_generation_at    timestamptz,
    generation_number     integer       NOT NULL CHECK (generation_number >= 0),
    version               bigint        NOT NULL,
    created_at            timestamptz   NOT NULL,
    updated_at            timestamptz   NOT NULL,
    UNIQUE (market_id, reference),
    UNIQUE (market_id, offer_id),
    UNIQUE (id, market_id)
);
CREATE INDEX agreements_market_status ON agreements (market_id, status);

-- The policy versions in force when the agreement was made (P0.22), one per kind that was
-- configured. A change request is evaluated with these, never with "the current" policy.
CREATE TABLE agreement_policies (
    agreement_id  uuid        NOT NULL REFERENCES agreements (id) ON DELETE CASCADE,
    policy_kind   varchar(20) NOT NULL
        CHECK (policy_kind IN ('CANCELLATION', 'RESCHEDULING', 'REFUND', 'OVERTIME', 'REPLACEMENT')),
    config_type   text        NOT NULL,
    config_key    text        NOT NULL,
    config_number integer     NOT NULL CHECK (config_number > 0),
    content_hash  text        NOT NULL,
    PRIMARY KEY (agreement_id, policy_kind)
);

-- Schedules: the agreement's recurrence rule, versioned. Number 1 comes with the agreement; a scope
-- change proposes the next number (effective_from NULL), and applying it makes it effective from an
-- instant and ends the previous one there (effective_until). Slots are generated only from the
-- schedule in effect at their start.
--   ONE_TIME  one slot: starts_on at start_time.
--   WEEKLY    every weekday in `weekdays` (ISO names, comma-separated, in week order) from starts_on
--             to ends_on (inclusive, NULL = open-ended), in every interval_weeks-th week counted
--             from the week of starts_on (weeks start on Monday).
-- start_time is local to the agreement's time zone; duration_minutes is elapsed time.
CREATE TABLE schedules (
    id               uuid        PRIMARY KEY,
    market_id        uuid        NOT NULL REFERENCES markets (id),
    agreement_id     uuid        NOT NULL,
    number           integer     NOT NULL CHECK (number > 0),
    rule_type        varchar(10) NOT NULL CHECK (rule_type IN ('ONE_TIME', 'WEEKLY')),
    starts_on        date        NOT NULL,
    ends_on          date,
    weekdays         varchar(70)
        CHECK (weekdays ~ '^(MONDAY|TUESDAY|WEDNESDAY|THURSDAY|FRIDAY|SATURDAY|SUNDAY)(,(MONDAY|TUESDAY|WEDNESDAY|THURSDAY|FRIDAY|SATURDAY|SUNDAY))*$'),
    start_time       time        NOT NULL,
    duration_minutes integer     NOT NULL CHECK (duration_minutes > 0 AND duration_minutes <= 1440),
    interval_weeks   integer     CHECK (interval_weeks > 0),
    effective_from   timestamptz,
    effective_until  timestamptz,
    version          bigint      NOT NULL,
    created_at       timestamptz NOT NULL,
    updated_at       timestamptz NOT NULL,
    UNIQUE (agreement_id, number),
    UNIQUE (id, agreement_id),
    FOREIGN KEY (agreement_id, market_id) REFERENCES agreements (id, market_id),
    CHECK ((rule_type = 'ONE_TIME' AND weekdays IS NULL AND interval_weeks IS NULL AND ends_on IS NULL)
        OR (rule_type = 'WEEKLY' AND weekdays IS NOT NULL AND interval_weeks IS NOT NULL)),
    CHECK (ends_on IS NULL OR ends_on >= starts_on),
    CHECK (effective_until IS NULL OR (effective_from IS NOT NULL AND effective_until >= effective_from))
);
CREATE INDEX schedules_market_agreement ON schedules (market_id, agreement_id);

-- Occurrences: the visits (one-time orders, recurring plans) and shifts (placements) a schedule
-- generates (Design §4.3).
--   slot_local_start  the schedule slot the occurrence was generated for, local to time_zone. One
--                     occurrence per slot and agreement, so generation is idempotent: a slot that
--                     already has an occurrence, in any status, is never generated again, and a
--                     skipped or rescheduled visit does not come back. A plan change that removes an
--                     unlocked occurrence cancels it and releases its slot (NULL), so a later plan may
--                     use the slot again. NULL too for an occurrence made by a reschedule, which
--                     replaces the one in replaces_occurrence_id rather than filling a slot.
--   starts_at/ends_at the instants, worked out from the local slot in time_zone. A slot moved off a
--                     public holiday starts on its new day; an approved extension moves ends_at.
--   time_range        [starts_at, ends_at) as a range, indexed for overlap queries: provider
--                     assignment (P1.C1) builds its holds and exclusion constraint on it (§8.6).
CREATE TABLE occurrences (
    id                     uuid        PRIMARY KEY,
    market_id              uuid        NOT NULL REFERENCES markets (id),
    agreement_id           uuid        NOT NULL,
    schedule_id            uuid        NOT NULL,
    status                 varchar(20) NOT NULL
        CHECK (status IN ('SCHEDULED', 'PROVIDER_CONFIRMED', 'EN_ROUTE', 'ARRIVED', 'IN_PROGRESS', 'COMPLETED',
                          'MISSED', 'NO_ACCESS', 'SKIPPED', 'RESCHEDULED', 'CANCELLED')),
    slot_local_start       timestamp,
    starts_at              timestamptz NOT NULL,
    ends_at                timestamptz NOT NULL,
    time_zone              text        NOT NULL,
    on_public_holiday      boolean     NOT NULL,
    extended_minutes       integer     NOT NULL CHECK (extended_minutes >= 0),
    replaces_occurrence_id uuid,
    time_range             tstzrange   GENERATED ALWAYS AS (tstzrange(starts_at, ends_at, '[)')) STORED,
    version                bigint      NOT NULL,
    created_at             timestamptz NOT NULL,
    updated_at             timestamptz NOT NULL,
    UNIQUE (agreement_id, slot_local_start),
    UNIQUE (id, agreement_id),
    FOREIGN KEY (agreement_id, market_id) REFERENCES agreements (id, market_id),
    FOREIGN KEY (schedule_id, agreement_id) REFERENCES schedules (id, agreement_id),
    FOREIGN KEY (replaces_occurrence_id, agreement_id) REFERENCES occurrences (id, agreement_id),
    CHECK (ends_at > starts_at),
    -- The last guard against two open visits of one agreement at the same time (for example two
    -- holiday slots moved onto one day). Deferred to commit, so one transaction may move a visit
    -- off an instant and put another there in any statement order.
    CONSTRAINT occurrences_one_open_visit_per_start
        EXCLUDE USING gist (agreement_id WITH =, starts_at WITH =)
        WHERE (status IN ('SCHEDULED', 'PROVIDER_CONFIRMED', 'EN_ROUTE', 'ARRIVED', 'IN_PROGRESS'))
        DEFERRABLE INITIALLY DEFERRED
);
CREATE INDEX occurrences_market_agreement_start ON occurrences (market_id, agreement_id, starts_at);
CREATE INDEX occurrences_market_time_range ON occurrences USING gist (market_id, time_range);

-- Why an occurrence is locked against plan regeneration, besides being inside the lock window
-- (Design §15.7: "not already assigned, notified or billed"). Set and cleared by the modules that
-- assign, notify and invoice, through the scheduling module's API.
CREATE TABLE occurrence_locks (
    occurrence_id uuid        NOT NULL REFERENCES occurrences (id) ON DELETE CASCADE,
    reason        varchar(20) NOT NULL CHECK (reason IN ('ASSIGNED', 'CUSTOMER_NOTIFIED', 'INVOICED')),
    PRIMARY KEY (occurrence_id, reason)
);

-- Change requests (Design §4.3, §8.5): records of their own, requested, then approved or declined
-- (or expired), and applied. The kind decides the target and the kind-specific columns:
--   RESCHEDULE    an occurrence; new_starts_at/new_ends_at; the new occurrence once applied
--   SKIP          an occurrence
--   EXTENSION     an occurrence; extension_minutes
--   PAUSE         the agreement; pause_starts_on to pause_ends_on, local dates, inclusive
--   SCOPE_CHANGE  the agreement; proposed_schedule_id, and optionally a new agreed price
--   REPLACEMENT   the agreement (a placement)
-- policy_* name the policy version the request was evaluated with (P0.22) and charge_* what it
-- costs the customer (an extension's charge is the price the caller gave, until P0.23).
CREATE TABLE change_requests (
    id                        uuid          PRIMARY KEY,
    market_id                 uuid          NOT NULL REFERENCES markets (id),
    agreement_id              uuid          NOT NULL,
    occurrence_id             uuid,
    kind                      varchar(20)   NOT NULL
        CHECK (kind IN ('RESCHEDULE', 'SKIP', 'PAUSE', 'EXTENSION', 'SCOPE_CHANGE', 'REPLACEMENT')),
    status                    varchar(20)   NOT NULL
        CHECK (status IN ('REQUESTED', 'APPROVED', 'DECLINED', 'EXPIRED', 'APPLIED')),
    -- Who asked: an actor type and its internal ID, never personal data.
    requested_by_type         varchar(20)   NOT NULL,
    requested_by_id           text          NOT NULL,
    expires_at                timestamptz   NOT NULL,
    new_starts_at             timestamptz,
    new_ends_at               timestamptz,
    extension_minutes         integer       CHECK (extension_minutes > 0),
    pause_starts_on           date,
    pause_ends_on             date,
    proposed_schedule_id      uuid,
    new_price_amount          numeric(19,4) CHECK (new_price_amount >= 0),
    new_price_currency        char(3)       REFERENCES currencies (code),
    policy_type               text,
    policy_key                text,
    policy_number             integer       CHECK (policy_number > 0),
    policy_content_hash       text,
    evaluated_at              timestamptz,
    charge_outcome            varchar(10)   CHECK (charge_outcome IN ('FREE', 'FEE')),
    charge_amount             numeric(19,4) CHECK (charge_amount >= 0),
    charge_currency           char(3)       REFERENCES currencies (code),
    provider_compensated      boolean,
    replacement_occurrence_id uuid,
    decided_at                timestamptz,
    applied_at                timestamptz,
    version                   bigint        NOT NULL,
    created_at                timestamptz   NOT NULL,
    updated_at                timestamptz   NOT NULL,
    FOREIGN KEY (agreement_id, market_id) REFERENCES agreements (id, market_id),
    FOREIGN KEY (occurrence_id, agreement_id) REFERENCES occurrences (id, agreement_id),
    FOREIGN KEY (replacement_occurrence_id, agreement_id) REFERENCES occurrences (id, agreement_id),
    FOREIGN KEY (proposed_schedule_id, agreement_id) REFERENCES schedules (id, agreement_id),
    CHECK ((kind IN ('RESCHEDULE', 'SKIP', 'EXTENSION')) = (occurrence_id IS NOT NULL)),
    CHECK ((kind = 'RESCHEDULE') = (new_starts_at IS NOT NULL AND new_ends_at IS NOT NULL)),
    CHECK (new_ends_at IS NULL OR new_ends_at > new_starts_at),
    CHECK (replacement_occurrence_id IS NULL OR kind = 'RESCHEDULE'),
    CHECK ((kind = 'EXTENSION') = (extension_minutes IS NOT NULL)),
    CHECK ((kind = 'PAUSE') = (pause_starts_on IS NOT NULL AND pause_ends_on IS NOT NULL)),
    CHECK (pause_ends_on IS NULL OR pause_ends_on >= pause_starts_on),
    CHECK ((kind = 'SCOPE_CHANGE') = (proposed_schedule_id IS NOT NULL)),
    CHECK ((new_price_amount IS NULL) = (new_price_currency IS NULL)),
    CHECK (new_price_amount IS NULL OR kind = 'SCOPE_CHANGE'),
    CHECK ((policy_type IS NULL) = (policy_key IS NULL) AND (policy_key IS NULL) = (policy_number IS NULL)
        AND (policy_number IS NULL) = (policy_content_hash IS NULL)),
    CHECK ((charge_amount IS NULL) = (charge_currency IS NULL)),
    CHECK (charge_outcome IS NULL OR charge_amount IS NOT NULL)
);
CREATE INDEX change_requests_market_agreement ON change_requests (market_id, agreement_id);
-- At most one open request of a kind per target, so two skips of one visit cannot both be approved.
CREATE UNIQUE INDEX change_requests_one_open_per_occurrence ON change_requests (occurrence_id, kind)
    WHERE status = 'REQUESTED' AND occurrence_id IS NOT NULL;
CREATE UNIQUE INDEX change_requests_one_open_per_agreement ON change_requests (agreement_id, kind)
    WHERE status = 'REQUESTED' AND occurrence_id IS NULL;
