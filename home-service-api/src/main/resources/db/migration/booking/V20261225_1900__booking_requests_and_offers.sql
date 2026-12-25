-- Requests, offers and offer versions (Plan P1.A1; Design §6.2, §5.3, §8.5, §15.5, §15.7; contract
-- contracts/openapi/modules/booking.yaml).
--
-- PERSONAL DATA (Design §7.2, §12.2, §15.5): a request's form answers, service address, recipient
-- contact and customer notes, and an offer version's answers, are personal data. The booking module
-- never logs them or puts them in an event; fixtures and examples use only obviously fake ones. The
-- driver's server error details (which would carry a failing row) are suppressed for every
-- connection by the shared task H-3.
--
-- JSON columns are `text` holding a JSON document (checked here), mapped by booking's converters,
-- like scheduling's service_address: answers (object), service_address (object of strings),
-- preferred_schedule and schedule (object), recipient (object), inclusions, exclusions and policies
-- (arrays).
--
-- Status columns hold the status domains of Design §8.5. Every status change goes through booking's
-- transition tables (RequestLifecycle, OfferLifecycle) and is written to the status history.

CREATE TABLE service_requests (
    id                         uuid          PRIMARY KEY,
    market_id                  uuid          NOT NULL REFERENCES markets (id),
    reference                  varchar(16)   NOT NULL,
    -- The payer: the identity account ID of the customer (Plan P1.W0-C). No foreign key: identity's
    -- tables are that module's own.
    customer_id                uuid          NOT NULL,
    -- The operator who started it on the customer's behalf; NULL for self-service.
    created_by_staff_id        uuid,
    source                     varchar(20)   NOT NULL
        CHECK (source IN ('SELF_SERVICE', 'PHONE', 'WHATSAPP', 'TELEGRAM')),
    status                     varchar(30)   NOT NULL
        CHECK (status IN ('DRAFT', 'SUBMITTED', 'UNDER_REVIEW', 'CLARIFICATION_REQUIRED', 'SHORTLISTING',
                          'MEET_AND_GREET', 'OFFERED', 'ACCEPTED', 'WITHDRAWN', 'DECLINED', 'EXPIRED')),
    service_code               varchar(60)   NOT NULL,
    variant_code               varchar(60),
    model                      varchar(20)
        CHECK (model IN ('ONE_TIME_VISIT', 'RECURRING_PLAN', 'PLACEMENT')),
    -- The answers with the published form version they were given to (Design §5.6): all three or none.
    form_number                integer       CHECK (form_number > 0),
    form_version_id            uuid,
    answers                    text          CHECK (jsonb_typeof(answers::jsonb) = 'object'),
    service_address            text          CHECK (jsonb_typeof(service_address::jsonb) = 'object'),
    -- The coverage zone the map pin falls in, resolved by the backend at submission.
    zone_id                    uuid,
    preferred_schedule         text          CHECK (jsonb_typeof(preferred_schedule::jsonb) = 'object'),
    recipient                  text          CHECK (jsonb_typeof(recipient::jsonb) = 'object'),
    customer_notes             varchar(1000),
    clarification_message      varchar(1000),
    clarification_requested_at timestamptz,
    clarification_response     varchar(2000),
    clarification_responded_at timestamptz,
    submitted_at               timestamptz,
    offer_expected_by          timestamptz,
    sla_kind                   varchar(20)   CHECK (sla_kind IN ('FIRST_RESPONSE', 'QUOTE')),
    sla_due_at                 timestamptz,
    -- The customer's own reason for withdrawing it. Personal data that can be erased; the status
    -- history (append-only) records only that a reason was given.
    withdrawal_reason          varchar(500),
    version                    bigint        NOT NULL,
    created_at                 timestamptz   NOT NULL,
    updated_at                 timestamptz   NOT NULL,
    UNIQUE (market_id, reference),
    UNIQUE (id, market_id),
    FOREIGN KEY (zone_id, market_id) REFERENCES coverage_zones (id, market_id),
    CHECK ((form_number IS NULL) = (form_version_id IS NULL) AND (form_number IS NULL) = (answers IS NULL)),
    CHECK ((sla_kind IS NULL) = (sla_due_at IS NULL)),
    CHECK (clarification_message IS NULL OR clarification_requested_at IS NOT NULL),
    CHECK (clarification_response IS NULL OR clarification_responded_at IS NOT NULL)
);
-- The customer's own list, newest first.
CREATE INDEX service_requests_market_customer ON service_requests (market_id, customer_id, created_at DESC);
-- The staff queue, by status and SLA.
CREATE INDEX service_requests_market_status_sla ON service_requests (market_id, status, sla_due_at);

-- An offer for a request. OPEN-QUESTION (P1.A0-C, Q15, https://github.com/zekariass/home-service/issues/72):
-- one offer per request; every change is a version of it (the UNIQUE request_id).
CREATE TABLE offers (
    id                  uuid        PRIMARY KEY,
    market_id           uuid        NOT NULL REFERENCES markets (id),
    reference           varchar(16) NOT NULL,
    request_id          uuid        NOT NULL,
    created_by_staff_id uuid        NOT NULL,
    -- When the offer or one of its versions last changed. Every change of a version touches it,
    -- so the offer's version (its lockVersion) changes with every version transition.
    changed_at          timestamptz NOT NULL,
    version             bigint      NOT NULL,
    created_at          timestamptz NOT NULL,
    updated_at          timestamptz NOT NULL,
    UNIQUE (market_id, reference),
    UNIQUE (id, market_id),
    UNIQUE (request_id),
    FOREIGN KEY (request_id, market_id) REFERENCES service_requests (id, market_id)
);

-- One version of an offer (Design §15.7, "Offer (versions)"). A version never changes once sent; a
-- change is a new version.
CREATE TABLE offer_versions (
    id                   uuid          PRIMARY KEY,
    market_id            uuid          NOT NULL REFERENCES markets (id),
    offer_id             uuid          NOT NULL,
    number               integer       NOT NULL CHECK (number > 0),
    status               varchar(20)   NOT NULL
        CHECK (status IN ('DRAFT', 'SENT', 'ACCEPTED', 'REJECTED', 'EXPIRED', 'WITHDRAWN', 'SUPERSEDED')),
    agreement_kind       varchar(20)   NOT NULL
        CHECK (agreement_kind IN ('ONE_TIME_ORDER', 'RECURRING_PLAN', 'PLACEMENT')),
    service_code         varchar(60)   NOT NULL,
    variant_code         varchar(60)   NOT NULL,
    schedule             text          NOT NULL CHECK (jsonb_typeof(schedule::jsonb) = 'object'),
    -- The IANA time zone of the service location (its city's), in which the schedule is.
    time_zone            text          NOT NULL,
    form_number          integer       NOT NULL CHECK (form_number > 0),
    form_version_id      uuid          NOT NULL,
    answers              text          NOT NULL CHECK (jsonb_typeof(answers::jsonb) = 'object'),
    -- The price conditions the snapshot was calculated with, comma-separated.
    conditions           varchar(200)  NOT NULL
        CHECK (conditions ~ '^((URGENT|SAME_DAY|PUBLIC_HOLIDAY|OUT_OF_HOURS)(,(URGENT|SAME_DAY|PUBLIC_HOLIDAY|OUT_OF_HOURS))*)?$'),
    -- The pricing module's immutable price snapshot (Design §10.6); no foreign key, it is pricing's table.
    price_snapshot_id    uuid          NOT NULL,
    -- The pay-book version in force when the version was priced (Design §5.6), if one was.
    pay_book_key         text,
    pay_book_number      integer       CHECK (pay_book_number > 0),
    pay_book_hash        text,
    inclusions           text          NOT NULL CHECK (jsonb_typeof(inclusions::jsonb) = 'array'),
    exclusions           text          NOT NULL CHECK (jsonb_typeof(exclusions::jsonb) = 'array'),
    policies             text          NOT NULL CHECK (jsonb_typeof(policies::jsonb) = 'array'),
    provider_arrangement varchar(30)   NOT NULL
        CHECK (provider_arrangement IN ('TO_BE_ASSIGNED', 'PROVISIONALLY_ALLOCATED')),
    provider_id          uuid,
    message_to_customer  varchar(1000),
    created_by_staff_id  uuid          NOT NULL,
    sent_at              timestamptz,
    expires_at           timestamptz,
    decided_at           timestamptz,
    rejection_reason     varchar(500),
    withdrawal_reason    varchar(500),
    withdrawal_message   varchar(500),
    -- Set when the version is accepted: the agreement (scheduling) and its first invoice (billing).
    accepted_at          timestamptz,
    agreement_id         uuid,
    invoice_id           uuid,
    version              bigint        NOT NULL,
    created_at           timestamptz   NOT NULL,
    updated_at           timestamptz   NOT NULL,
    UNIQUE (offer_id, number),
    FOREIGN KEY (offer_id, market_id) REFERENCES offers (id, market_id),
    CHECK ((pay_book_key IS NULL) = (pay_book_number IS NULL) AND (pay_book_key IS NULL) = (pay_book_hash IS NULL)),
    CHECK ((provider_arrangement = 'PROVISIONALLY_ALLOCATED') = (provider_id IS NOT NULL)),
    CHECK ((sent_at IS NULL) = (expires_at IS NULL)),
    CHECK (status <> 'SENT' OR sent_at IS NOT NULL),
    CHECK ((status = 'ACCEPTED') = (accepted_at IS NOT NULL)),
    CHECK ((accepted_at IS NULL) = (agreement_id IS NULL) AND (accepted_at IS NULL) = (invoice_id IS NULL))
);
-- At most one open draft, one SENT (acceptable) and one ACCEPTED version per offer (booking.yaml,
-- "Offer versions"): the database backs the rule the transition tables apply, so two concurrent
-- sends or acceptances can never both commit.
CREATE UNIQUE INDEX offer_versions_one_draft ON offer_versions (offer_id) WHERE status = 'DRAFT';
CREATE UNIQUE INDEX offer_versions_one_sent ON offer_versions (offer_id) WHERE status = 'SENT';
CREATE UNIQUE INDEX offer_versions_one_accepted ON offer_versions (offer_id) WHERE status = 'ACCEPTED';
CREATE INDEX offer_versions_market_offer ON offer_versions (market_id, offer_id);
