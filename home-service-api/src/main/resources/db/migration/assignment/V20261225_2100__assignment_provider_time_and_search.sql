-- The assignment module's first tables (Plan P1.C1, part C1a; contracts/openapi/modules/assignment.yaml,
-- CONCURRENCY, HOLDS, CANDIDATE SEARCH; Design §8.1, §8.2, §8.6, §15.4): provider time (holds and
-- commitments) with its exclusion constraint, the per-provider work locks, the obfuscated search
-- points, the request targets booking records for the candidate search, and the search rate log.
--
-- No table here has a foreign key to another module's business tables (providers, offers, requests,
-- customers): their IDs are opaque here, and the owning modules reach this one only through its
-- published services (assignment.yaml, MODULE DEPENDENCIES). Platform and market configuration
-- (markets, coverage zones) are referenced as everywhere else, with the same-market keys.

-- One row per provider and market, inserted the first time it is needed, and locked with
-- SELECT ... FOR UPDATE by every transaction that inserts, lengthens, ends or lazily expires one of
-- the provider's time blocks, before it counts their blocks and checks the work limits (CONCURRENCY,
-- "Provider lock", lock-order step 3). The exclusion constraint below stops overlaps; this lock stops
-- two non-overlapping blocks that together exceed a work limit (write skew).
CREATE TABLE provider_work_locks (
    id          uuid        PRIMARY KEY,
    market_id   uuid        NOT NULL REFERENCES markets (id),
    provider_id uuid        NOT NULL,
    created_at  timestamptz NOT NULL,
    UNIQUE (market_id, provider_id)
);

-- Reserved provider time (Design §8.6): every hold and every commitment is one row.
-- kind            HOLD: time held for a booking offer version or a pending assignment, with its own
--                 lifecycle (hold_status, transition table assignment.hold). COMMITMENT: the time of
--                 an ACCEPTED assignment (added by P1.C1b), active while the assignment is ACCEPTED.
-- owner_type,     what holds the time: OFFER_VERSION (owner_id the opaque booking offer ID, with
-- owner_id,       offer_version) or ASSIGNMENT (owner_id the assignment ID, P1.C1b). Opaque: no
-- offer_version   foreign key, and nothing here names the customer, the address or the service.
-- starts_at,      the job's time (an occurrence's, or the time a booking offer names).
-- ends_at
-- buffer_minutes  the travel buffer the block was inserted with (Q11); it is kept when the market's
--                 travel buffer changes later.
-- blocked_until   ends_at plus the buffer: the block covers [starts_at, blocked_until).
-- period          the same range, generated, which the exclusion constraint compares.
-- active          whether the block reserves time. Ending a block sets it false before any block
--                 that replaces it is inserted, in the same transaction.
-- hold_status     a hold's status (ACTIVE, RELEASED, EXPIRED, CONVERTED); NULL for a commitment.
-- expires_at      when a hold ends by itself (the offer version's expiry, or the assignment's
--                 candidate hold or respondBy); NULL for a commitment. A hold past it is expired
--                 lazily under the provider lock before the provider's next block is inserted.
-- ended_at,       when and why the block stopped reserving time (codes only, never free text).
-- end_reason
CREATE TABLE provider_time_blocks (
    id             uuid        PRIMARY KEY,
    market_id      uuid        NOT NULL REFERENCES markets (id),
    provider_id    uuid        NOT NULL,
    kind           varchar(16) NOT NULL CHECK (kind IN ('HOLD', 'COMMITMENT')),
    owner_type     varchar(16) NOT NULL CHECK (owner_type IN ('OFFER_VERSION', 'ASSIGNMENT')),
    owner_id       uuid        NOT NULL,
    offer_version  integer     CHECK (offer_version > 0),
    starts_at      timestamptz NOT NULL,
    ends_at        timestamptz NOT NULL,
    buffer_minutes integer     NOT NULL CHECK (buffer_minutes >= 0),
    blocked_until  timestamptz NOT NULL,
    period         tstzrange   NOT NULL GENERATED ALWAYS AS (tstzrange(starts_at, blocked_until, '[)')) STORED,
    active         boolean     NOT NULL,
    hold_status    varchar(16) CHECK (hold_status IN ('ACTIVE', 'RELEASED', 'EXPIRED', 'CONVERTED')),
    expires_at     timestamptz,
    ended_at       timestamptz,
    end_reason     varchar(40),
    version        bigint      NOT NULL,
    created_at     timestamptz NOT NULL,
    updated_at     timestamptz NOT NULL,
    UNIQUE (id, market_id),
    CONSTRAINT provider_time_blocks_times CHECK (starts_at < ends_at AND blocked_until >= ends_at),
    CONSTRAINT provider_time_blocks_hold_fields CHECK (
        (kind = 'HOLD' AND hold_status IS NOT NULL AND expires_at IS NOT NULL AND active = (hold_status = 'ACTIVE'))
        OR (kind = 'COMMITMENT' AND hold_status IS NULL AND expires_at IS NULL AND owner_type = 'ASSIGNMENT')),
    CONSTRAINT provider_time_blocks_offer_version CHECK ((owner_type = 'OFFER_VERSION') = (offer_version IS NOT NULL)),
    CONSTRAINT provider_time_blocks_ended CHECK (active = (ended_at IS NULL)),
    -- Two active blocks of one provider never overlap, whatever the path that inserts them
    -- (CONCURRENCY): the second insert fails with SQLSTATE 23P01 and its transaction rolls back.
    -- Every block includes its travel buffer, so two blocks are at least the buffer apart.
    CONSTRAINT provider_time_blocks_no_overlap
        EXCLUDE USING gist (market_id WITH =, provider_id WITH =, period WITH &&) WHERE (active)
);

-- One hold per booking offer version, ever: placing it again is answered with the same hold.
CREATE UNIQUE INDEX provider_time_blocks_offer_version_hold ON provider_time_blocks (market_id, owner_id, offer_version)
    WHERE owner_type = 'OFFER_VERSION';

-- The blocks of an owner (an offer's holds, an assignment's hold and commitment).
CREATE INDEX provider_time_blocks_owner ON provider_time_blocks (market_id, owner_type, owner_id);

-- Holds still ACTIVE, by expiry, for lazy expiry under the provider lock.
CREATE INDEX provider_time_blocks_active_holds ON provider_time_blocks (market_id, provider_id, expires_at)
    WHERE hold_status = 'ACTIVE';

-- The obfuscated search point of each provider (assignment.yaml, CANDIDATE SEARCH, Q12, Q20): a
-- stored random displacement of the home location, between the market's minimum and maximum offset
-- from it, from which every distance this module computes is measured. Nothing derived from the home
-- coordinates is kept here besides the point itself, and the point is never returned, logged, put
-- in an event or shown to anyone.
-- drawn_at         when the current point was drawn.
-- review_required  a redraw was refused by the yearly cap: the provider is left out of every
--                  candidate search until staff review the point (Follow-ups); the old point is kept.
-- Deleted at offboarding (ProviderStatusChanged to OFFBOARDED), with its redraws.
CREATE TABLE provider_search_points (
    id                 uuid                   PRIMARY KEY,
    market_id          uuid                   NOT NULL REFERENCES markets (id),
    provider_id        uuid                   NOT NULL,
    point              geography(Point, 4326) NOT NULL,
    drawn_at           timestamptz            NOT NULL,
    review_required    boolean                NOT NULL,
    review_required_at timestamptz,
    version            bigint                 NOT NULL,
    created_at         timestamptz            NOT NULL,
    updated_at         timestamptz            NOT NULL,
    UNIQUE (market_id, provider_id),
    CHECK (review_required = (review_required_at IS NOT NULL))
);

CREATE INDEX provider_search_points_point ON provider_search_points USING gist (point);

-- Each redraw of a search point (the first draw is not one), for the yearly cap
-- (providerSearchPointRedrawsPerYear, Q20). A time only, never coordinates.
CREATE TABLE provider_search_point_redraws (
    id          uuid        PRIMARY KEY,
    market_id   uuid        NOT NULL REFERENCES markets (id),
    provider_id uuid        NOT NULL,
    redrawn_at  timestamptz NOT NULL
);

CREATE INDEX provider_search_point_redraws_provider ON provider_search_point_redraws (market_id, provider_id, redrawn_at);

-- What a candidate search for a booking request needs, as booking records it with
-- CandidateTargets.record when staff review or change the request (assignment.yaml, MODULE
-- DEPENDENCIES, "A REQUEST target"), so assignment never calls booking. Forgotten when booking says
-- so (the request is closed or its offer accepted), or requestTargetRetentionDays after it was last
-- recorded (a timer).
-- PERSONAL DATA: the map pin locates the customer's home (Design §7.2, §12.2). It is never logged,
-- returned or put in an event, and used only to measure distances inside the backend.
-- pin_latitude, pin_longitude  the map pin, WGS 84 decimal degrees, as booking passes it; NULL while
--                  the request has no address (searches are then answered service_location_unknown).
-- pin              the same pin as PostGIS geography, generated, for distance queries in metres.
-- coverage_zone_id the coverage zone the pin falls in.
-- language_codes   the languages the household asked for (Design §8.1 language match).
-- customer_id      the customer (recipient) of the request, for continuity and household blocks.
-- search_count     candidate searches of this target so far: moving the pin of a searched target is
--                  recorded in the AuditLog with this count (CANDIDATE SEARCH).
-- recorded_at,     when and by whom booking last recorded it (the staff actor who changed it).
-- recorded_by_*
CREATE TABLE candidate_request_targets (
    id               uuid             PRIMARY KEY,
    market_id        uuid             NOT NULL REFERENCES markets (id),
    request_id       uuid             NOT NULL,
    service_code     varchar(64)      NOT NULL,
    variant_code     varchar(64),
    risk_tier_code   varchar(64)      NOT NULL,
    pin_latitude     double precision CHECK (pin_latitude BETWEEN -90 AND 90),
    pin_longitude    double precision CHECK (pin_longitude BETWEEN -180 AND 180),
    pin              geography(Point, 4326) GENERATED ALWAYS AS (
                         CASE WHEN pin_latitude IS NULL THEN NULL
                              ELSE ST_SetSRID(ST_MakePoint(pin_longitude, pin_latitude), 4326)::geography END) STORED,
    coverage_zone_id uuid,
    language_codes   varchar(8)[]     NOT NULL,
    customer_id      uuid,
    search_count     integer          NOT NULL CHECK (search_count >= 0),
    recorded_at      timestamptz      NOT NULL,
    recorded_by_type varchar(16)      NOT NULL,
    recorded_by_id   varchar(200)     NOT NULL,
    version          bigint           NOT NULL,
    created_at       timestamptz      NOT NULL,
    updated_at       timestamptz      NOT NULL,
    UNIQUE (market_id, request_id),
    CHECK ((pin_latitude IS NULL) = (pin_longitude IS NULL)),
    CHECK ((pin_latitude IS NULL) = (coverage_zone_id IS NULL)),
    FOREIGN KEY (coverage_zone_id, market_id) REFERENCES coverage_zones (id, market_id)
);

-- One row per candidate search, for the per-staff-user rate limit (candidateSearchesPerStaffPerHour,
-- Q12). Who and when only; what was searched is in the AuditLog. A user's rows older than the
-- window are deleted at their next search.
CREATE TABLE candidate_searches (
    id            uuid        PRIMARY KEY,
    market_id     uuid        NOT NULL REFERENCES markets (id),
    staff_user_id uuid        NOT NULL,
    searched_at   timestamptz NOT NULL
);

CREATE INDEX candidate_searches_staff ON candidate_searches (market_id, staff_user_id, searched_at);
