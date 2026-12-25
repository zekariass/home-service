-- Provider availability (Plan P1.B1, part b; contract contracts/openapi/modules/provider.yaml,
-- P1.B0-C; Design §7.2, §8.6): the weekly pattern, exceptions (a day off or a day with changed
-- hours) and leave requests. Together they are the availability calendar, the "one availability
-- source" that assignment reads (P1.C1) and from which it subtracts its own holds and commitments.
--
-- Times are wall-clock times in the provider's time zone (`provider_availabilities.time_zone`,
-- the IANA zone of the provider's city), dates are local dates in that zone. Instants are
-- computed from them when the calendar is read, never stored, so a change of the zone's rules
-- (a new DST law) applies to every future day without a data migration. Every other instant is
-- UTC (timestamptz).
--
-- Leave requests are a status domain (LeaveLifecycle); every status change is recorded in the
-- administration module's status history (record type provider.leave-request). Notes and messages
-- are free text, never logged.

-- The availability of one provider: its zone and its own optimistic-lock version, which every
-- change of the pattern or the exceptions bumps (provider.yaml AdminProviderAvailability).
-- Created by the first change; a provider without a row has no availability.
CREATE TABLE provider_availabilities (
    id                  uuid        PRIMARY KEY,
    market_id           uuid        NOT NULL REFERENCES markets (id),
    provider_id         uuid        NOT NULL,
    -- IANA time zone, for example Africa/Addis_Ababa: the zone the wall-clock times are in.
    time_zone           text        NOT NULL,
    -- When, and by whom, the weekly pattern or the exceptions last changed.
    changed_at          timestamptz NOT NULL,
    updated_by_type     varchar(10) NOT NULL CHECK (updated_by_type IN ('PROVIDER', 'STAFF', 'SYSTEM')),
    updated_by_staff_id uuid,
    version             bigint      NOT NULL,
    created_at          timestamptz NOT NULL,
    updated_at          timestamptz NOT NULL,
    CONSTRAINT provider_availabilities_provider_key UNIQUE (provider_id),
    CONSTRAINT provider_availabilities_provider_fkey FOREIGN KEY (provider_id, market_id)
        REFERENCES providers (id, market_id),
    CONSTRAINT provider_availabilities_staff_updater
        CHECK ((updated_by_type = 'STAFF') = (updated_by_staff_id IS NOT NULL))
);
CREATE INDEX provider_availabilities_market ON provider_availabilities (market_id, provider_id);

-- The weekly pattern: time ranges on weekdays, every week. Slots of one day never overlap (the
-- service checks it; provider.yaml WeeklyPatternInput) and never cross midnight (TimeSlot).
CREATE TABLE provider_weekly_slots (
    id          uuid        PRIMARY KEY,
    market_id   uuid        NOT NULL REFERENCES markets (id),
    provider_id uuid        NOT NULL,
    weekday     varchar(9)  NOT NULL
                CHECK (weekday IN ('MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY')),
    start_time  time        NOT NULL,
    end_time    time        NOT NULL,
    version     bigint      NOT NULL,
    created_at  timestamptz NOT NULL,
    updated_at  timestamptz NOT NULL,
    CONSTRAINT provider_weekly_slots_provider_fkey FOREIGN KEY (provider_id, market_id)
        REFERENCES providers (id, market_id),
    CONSTRAINT provider_weekly_slots_range CHECK (start_time < end_time)
);
-- The availability query for assignment reads the slots of the weekdays a window touches.
CREATE INDEX provider_weekly_slots_market_weekday ON provider_weekly_slots (market_id, weekday, provider_id);
CREATE INDEX provider_weekly_slots_provider ON provider_weekly_slots (provider_id, weekday, start_time);

-- One local date that differs from the weekly pattern: DAY_OFF, or CHANGED_HOURS with its slots.
CREATE TABLE provider_availability_exceptions (
    id                  uuid        PRIMARY KEY,
    market_id           uuid        NOT NULL REFERENCES markets (id),
    provider_id         uuid        NOT NULL,
    exception_date      date        NOT NULL,
    kind                varchar(13) NOT NULL CHECK (kind IN ('DAY_OFF', 'CHANGED_HOURS')),
    created_by_type     varchar(10) NOT NULL CHECK (created_by_type IN ('PROVIDER', 'STAFF', 'SYSTEM')),
    created_by_staff_id uuid,
    version             bigint      NOT NULL,
    created_at          timestamptz NOT NULL,
    updated_at          timestamptz NOT NULL,
    CONSTRAINT provider_availability_exceptions_id_market_id_key UNIQUE (id, market_id),
    CONSTRAINT provider_availability_exceptions_provider_date_key UNIQUE (provider_id, exception_date),
    CONSTRAINT provider_availability_exceptions_provider_fkey FOREIGN KEY (provider_id, market_id)
        REFERENCES providers (id, market_id),
    CONSTRAINT provider_availability_exceptions_staff_creator
        CHECK ((created_by_type = 'STAFF') = (created_by_staff_id IS NOT NULL))
);
CREATE INDEX provider_availability_exceptions_market_date
    ON provider_availability_exceptions (market_id, exception_date, provider_id);

-- The slots of a CHANGED_HOURS exception.
CREATE TABLE provider_exception_slots (
    id           uuid        PRIMARY KEY,
    market_id    uuid        NOT NULL REFERENCES markets (id),
    exception_id uuid        NOT NULL,
    start_time   time        NOT NULL,
    end_time     time        NOT NULL,
    version      bigint      NOT NULL,
    created_at   timestamptz NOT NULL,
    updated_at   timestamptz NOT NULL,
    CONSTRAINT provider_exception_slots_exception_fkey FOREIGN KEY (exception_id, market_id)
        REFERENCES provider_availability_exceptions (id, market_id),
    CONSTRAINT provider_exception_slots_range CHECK (start_time < end_time)
);
CREATE INDEX provider_exception_slots_exception ON provider_exception_slots (exception_id, start_time);

-- Leave requests: whole local days, starts_on to ends_on inclusive (provider.yaml
-- LeaveRequestInput, Q13). APPROVED leave makes the days unavailable.
CREATE TABLE provider_leave_requests (
    id                    uuid         PRIMARY KEY,
    market_id             uuid         NOT NULL REFERENCES markets (id),
    provider_id           uuid         NOT NULL,
    starts_on             date         NOT NULL,
    ends_on               date         NOT NULL,
    status                varchar(10)  NOT NULL CHECK (status IN ('REQUESTED', 'APPROVED', 'DECLINED', 'CANCELLED')),
    -- The provider's note, shown to staff (never health details, Q13).
    note                  varchar(500),
    requested_by_type     varchar(10)  NOT NULL CHECK (requested_by_type IN ('PROVIDER', 'STAFF', 'SYSTEM')),
    requested_by_staff_id uuid,
    requested_at          timestamptz  NOT NULL,
    decided_by_type       varchar(10)  CHECK (decided_by_type IN ('PROVIDER', 'STAFF', 'SYSTEM')),
    decided_by_staff_id   uuid,
    decided_at            timestamptz,
    -- Internal, staff only.
    decision_note         varchar(500),
    message_to_provider   varchar(500),
    version               bigint       NOT NULL,
    created_at            timestamptz  NOT NULL,
    updated_at            timestamptz  NOT NULL,
    CONSTRAINT provider_leave_requests_provider_fkey FOREIGN KEY (provider_id, market_id)
        REFERENCES providers (id, market_id),
    CONSTRAINT provider_leave_requests_days CHECK (ends_on >= starts_on),
    CONSTRAINT provider_leave_requests_staff_requester
        CHECK ((requested_by_type = 'STAFF') = (requested_by_staff_id IS NOT NULL)),
    CONSTRAINT provider_leave_requests_decision CHECK ((decided_at IS NULL) = (decided_by_type IS NULL)),
    CONSTRAINT provider_leave_requests_staff_decider
        CHECK ((decided_by_type IS NOT DISTINCT FROM 'STAFF') = (decided_by_staff_id IS NOT NULL)),
    -- No two REQUESTED or APPROVED leave requests of a provider share a day. The service checks
    -- first under the provider lock and answers 422 leave_overlaps; this catches anything else.
    CONSTRAINT provider_leave_requests_no_overlap
        EXCLUDE USING gist (provider_id WITH =, daterange(starts_on, ends_on, '[]') WITH &&)
        WHERE (status IN ('REQUESTED', 'APPROVED'))
);
CREATE INDEX provider_leave_requests_provider ON provider_leave_requests (provider_id, id);
-- The staff queue: by status, the soonest start first.
CREATE INDEX provider_leave_requests_queue ON provider_leave_requests (market_id, status, starts_on, id);
-- The availability query for assignment: approved leave that has not ended before a window.
CREATE INDEX provider_leave_requests_approved ON provider_leave_requests (market_id, ends_on, starts_on)
    WHERE status = 'APPROVED';
