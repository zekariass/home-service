-- Provider module schema (Plan P1.B1; contract contracts/openapi/modules/provider.yaml, P1.B0-C):
-- provider records, the recruitment pipeline's stage outcomes, skills and certification levels,
-- category activations, coverage and preferred zones, the home location, documents and their
-- files, and the market's provider configuration (requirement sets per risk tier, skills and
-- their certification levels, the document expiry warning window), which the per-market
-- migrations seed.
--
-- Personal data lives here: names, phone numbers, the home location, document numbers. It is
-- never logged, never put into events, and the home location's coordinates are read only by the
-- audited staff operation and inside the backend (provider.yaml, "Personal and sensitive data").
--
-- Status changes of providers, stage outcomes and documents are recorded in the administration
-- module's status history; category activations, skills and access to withheld sections in its
-- audit log. Catalogue codes (categories, risk tiers, services) and identity account IDs are other
-- modules' identifiers, kept as values without a foreign key, as other modules do.

CREATE TABLE providers (
    id                       uuid         PRIMARY KEY,
    market_id                uuid         NOT NULL REFERENCES markets (id),
    reference                varchar(16)  NOT NULL,
    status                   varchar(20)  NOT NULL
                             CHECK (status IN ('APPLICANT', 'ACTIVE', 'SUSPENDED', 'OFFBOARDED', 'APPLICATION_CLOSED')),
    -- The internal reason of the last suspension, reinstatement, offboarding or closure.
    status_reason            varchar(500),
    status_changed_at        timestamptz  NOT NULL,
    -- The earliest stage an applicant still needs that is not PASSED (provider.yaml Q3), kept
    -- with every change so the pipeline board filters on it; null once activated or closed.
    current_stage            varchar(40),
    application_channel      varchar(20)  NOT NULL
                             CHECK (application_channel IN ('APP', 'FIELD_AGENT', 'REFERRAL', 'WALK_IN')),
    -- The identity module's provider account, once linked (provider.yaml Q10).
    account_id               uuid,
    full_name                varchar(200) NOT NULL CHECK (length(full_name) >= 1),
    first_name               varchar(100) NOT NULL CHECK (length(first_name) >= 1),
    -- E.164.
    phone_number             varchar(16)  NOT NULL CHECK (phone_number ~ '^\+[1-9][0-9]{7,14}$'),
    languages                varchar(3)[] NOT NULL,
    years_of_experience      integer      CHECK (years_of_experience BETWEEN 0 AND 70),
    applied_category_codes   varchar(60)[] NOT NULL,
    -- WGS 84, at most 6 decimal places (provider.yaml GeoPoint, Q12).
    home_latitude            numeric(8, 6) CHECK (home_latitude BETWEEN -90 AND 90),
    home_longitude           numeric(9, 6) CHECK (home_longitude BETWEEN -180 AND 180),
    -- The coverage zone the home location fell in when it was recorded; null when none.
    home_zone_id             uuid,
    home_location_updated_at timestamptz,
    -- Internal note of an application staff recorded (never personal data).
    intake_note              varchar(500),
    created_by_type          varchar(10)  NOT NULL CHECK (created_by_type IN ('PROVIDER', 'STAFF', 'SYSTEM')),
    created_by_staff_id      uuid,
    version                  bigint       NOT NULL,
    created_at               timestamptz  NOT NULL,
    updated_at               timestamptz  NOT NULL,
    CONSTRAINT providers_market_reference_key UNIQUE (market_id, reference),
    CONSTRAINT providers_id_market_id_key UNIQUE (id, market_id),
    CONSTRAINT providers_home_location_complete
        CHECK ((home_latitude IS NULL) = (home_longitude IS NULL)
               AND (home_latitude IS NULL) = (home_location_updated_at IS NULL)),
    CONSTRAINT providers_home_zone_needs_location CHECK (home_zone_id IS NULL OR home_latitude IS NOT NULL),
    CONSTRAINT providers_staff_creator CHECK ((created_by_type = 'STAFF') = (created_by_staff_id IS NOT NULL)),
    CONSTRAINT providers_home_zone_fkey FOREIGN KEY (home_zone_id, market_id) REFERENCES coverage_zones (id, market_id)
);

-- At most one open record (not APPLICATION_CLOSED or OFFBOARDED) per phone number and market, and
-- per account (provider.yaml Q2). The service checks first; these catch a concurrent duplicate.
CREATE UNIQUE INDEX providers_open_phone_number ON providers (market_id, phone_number)
    WHERE status NOT IN ('APPLICATION_CLOSED', 'OFFBOARDED');
CREATE UNIQUE INDEX providers_open_account ON providers (market_id, account_id)
    WHERE account_id IS NOT NULL AND status NOT IN ('APPLICATION_CLOSED', 'OFFBOARDED');
CREATE INDEX providers_market_status ON providers (market_id, status, id);

-- Preferred work areas (as the provider stated them) and coverage zones (set by staff, the area
-- assignment checks an address against), both coverage zones of the provider's market.
CREATE TABLE provider_zones (
    id               uuid        PRIMARY KEY,
    market_id        uuid        NOT NULL REFERENCES markets (id),
    provider_id      uuid        NOT NULL,
    kind             varchar(10) NOT NULL CHECK (kind IN ('PREFERRED', 'COVERAGE')),
    coverage_zone_id uuid        NOT NULL,
    version          bigint      NOT NULL,
    created_at       timestamptz NOT NULL,
    updated_at       timestamptz NOT NULL,
    CONSTRAINT provider_zones_provider_kind_zone_key UNIQUE (provider_id, kind, coverage_zone_id),
    CONSTRAINT provider_zones_provider_fkey FOREIGN KEY (provider_id, market_id) REFERENCES providers (id, market_id),
    CONSTRAINT provider_zones_zone_fkey FOREIGN KEY (coverage_zone_id, market_id) REFERENCES coverage_zones (id, market_id)
);
CREATE INDEX provider_zones_zone ON provider_zones (market_id, kind, coverage_zone_id);

-- The latest outcome of each pipeline stage of a provider; every outcome, with who and when, is
-- in the status history (record type provider.stage).
CREATE TABLE provider_stage_records (
    id                   uuid          PRIMARY KEY,
    market_id            uuid          NOT NULL REFERENCES markets (id),
    provider_id          uuid          NOT NULL,
    stage                varchar(40)   NOT NULL
                         CHECK (stage IN ('APPLICATION', 'SCREENING_CALL', 'INTERVIEW_AND_SKILLS_ASSESSMENT',
                                          'IDENTITY_AND_DOCUMENT_VERIFICATION', 'REFERENCE_CHECKS', 'POLICE_CLEARANCE',
                                          'HEALTH_CHECK', 'TRAINING', 'ACTIVATION')),
    outcome              varchar(10)   NOT NULL CHECK (outcome IN ('PASSED', 'FAILED')),
    recorded_by_type     varchar(10)   NOT NULL CHECK (recorded_by_type IN ('PROVIDER', 'STAFF', 'SYSTEM')),
    recorded_by_staff_id uuid,
    recorded_at          timestamptz   NOT NULL,
    -- The document a PASSED outcome rests on; for a FAILED outcome only a reference.
    document_id          uuid,
    -- The document's expiresOn at recording: the last day a PASSED outcome is satisfied.
    valid_until          date,
    note                 varchar(1000),
    version              bigint        NOT NULL,
    created_at           timestamptz   NOT NULL,
    updated_at           timestamptz   NOT NULL,
    CONSTRAINT provider_stage_records_provider_stage_key UNIQUE (provider_id, stage),
    CONSTRAINT provider_stage_records_provider_fkey FOREIGN KEY (provider_id, market_id)
        REFERENCES providers (id, market_id),
    CONSTRAINT provider_stage_records_staff_recorder
        CHECK ((recorded_by_type = 'STAFF') = (recorded_by_staff_id IS NOT NULL)),
    CONSTRAINT provider_stage_records_valid_until_needs_pass CHECK (valid_until IS NULL OR outcome = 'PASSED')
);

-- The skills a provider holds, with the certification level reached (Design §7.2, §7.4).
CREATE TABLE provider_skills (
    id                   uuid        PRIMARY KEY,
    market_id            uuid        NOT NULL REFERENCES markets (id),
    provider_id          uuid        NOT NULL,
    skill_code           varchar(60) NOT NULL,
    category_code        varchar(60) NOT NULL,
    certification_level  varchar(60),
    recorded_by_type     varchar(10) NOT NULL CHECK (recorded_by_type IN ('PROVIDER', 'STAFF', 'SYSTEM')),
    recorded_by_staff_id uuid,
    recorded_at          timestamptz NOT NULL,
    version              bigint      NOT NULL,
    created_at           timestamptz NOT NULL,
    updated_at           timestamptz NOT NULL,
    CONSTRAINT provider_skills_provider_skill_key UNIQUE (provider_id, skill_code),
    CONSTRAINT provider_skills_provider_fkey FOREIGN KEY (provider_id, market_id) REFERENCES providers (id, market_id),
    CONSTRAINT provider_skills_staff_recorder CHECK ((recorded_by_type = 'STAFF') = (recorded_by_staff_id IS NOT NULL))
);

-- The categories a provider is or was activated for (Design §7.3 step 9). Activating a category
-- again after a deactivation starts a new row.
CREATE TABLE provider_category_activations (
    id                       uuid         PRIMARY KEY,
    market_id                uuid         NOT NULL REFERENCES markets (id),
    provider_id              uuid         NOT NULL,
    category_code            varchar(60)  NOT NULL,
    active                   boolean      NOT NULL,
    activated_by_type        varchar(10)  NOT NULL CHECK (activated_by_type IN ('PROVIDER', 'STAFF', 'SYSTEM')),
    activated_by_staff_id    uuid,
    activated_at             timestamptz  NOT NULL,
    deactivated_by_type      varchar(10)  CHECK (deactivated_by_type IN ('PROVIDER', 'STAFF', 'SYSTEM')),
    deactivated_by_staff_id  uuid,
    deactivated_at           timestamptz,
    deactivation_reason      varchar(500),
    version                  bigint       NOT NULL,
    created_at               timestamptz  NOT NULL,
    updated_at               timestamptz  NOT NULL,
    CONSTRAINT provider_category_activations_provider_fkey FOREIGN KEY (provider_id, market_id)
        REFERENCES providers (id, market_id),
    CONSTRAINT provider_category_activations_deactivation
        CHECK (active = (deactivated_at IS NULL) AND (deactivated_at IS NULL) = (deactivated_by_type IS NULL))
);
CREATE UNIQUE INDEX provider_category_activations_active ON provider_category_activations (provider_id, category_code)
    WHERE active;

-- Identity documents, police clearances and health certificates (Design §7.2, §7.3).
CREATE TABLE provider_documents (
    id                    uuid         PRIMARY KEY,
    market_id             uuid         NOT NULL REFERENCES markets (id),
    provider_id           uuid         NOT NULL,
    kind                  varchar(20)  NOT NULL CHECK (kind IN ('IDENTITY_DOCUMENT', 'POLICE_CLEARANCE', 'HEALTH_CERTIFICATE')),
    id_type_code          varchar(40)  CHECK (id_type_code ~ '^[A-Z][A-Z0-9_]*$'),
    -- Sensitive: shown only to staff with the permission for the kind, never logged (Q11).
    document_number       varchar(50),
    issued_on             date,
    expires_on            date,
    status                varchar(20)  NOT NULL
                          CHECK (status IN ('AWAITING_FILES', 'PENDING_REVIEW', 'VERIFIED', 'REJECTED', 'EXPIRED',
                                            'SUPERSEDED', 'WITHDRAWN', 'REVOKED')),
    created_by_type       varchar(10)  NOT NULL CHECK (created_by_type IN ('PROVIDER', 'STAFF', 'SYSTEM')),
    created_by_staff_id   uuid,
    submitted_at          timestamptz,
    reviewed_by_type      varchar(10)  CHECK (reviewed_by_type IN ('PROVIDER', 'STAFF', 'SYSTEM')),
    reviewed_by_staff_id  uuid,
    reviewed_at           timestamptz,
    review_note           varchar(500),
    message_to_provider   varchar(500),
    -- When the expiry warning timer is due, set when a document with an expiresOn is verified.
    expiry_warning_at     timestamptz,
    version               bigint       NOT NULL,
    created_at            timestamptz  NOT NULL,
    updated_at            timestamptz  NOT NULL,
    CONSTRAINT provider_documents_id_market_id_key UNIQUE (id, market_id),
    -- The key a stage record points at: a document of the same provider, in the same market.
    CONSTRAINT provider_documents_id_provider_market_key UNIQUE (id, provider_id, market_id),
    CONSTRAINT provider_documents_provider_fkey FOREIGN KEY (provider_id, market_id) REFERENCES providers (id, market_id),
    CONSTRAINT provider_documents_id_type_for_identity
        CHECK ((kind = 'IDENTITY_DOCUMENT') = (id_type_code IS NOT NULL)),
    CONSTRAINT provider_documents_staff_creator
        CHECK ((created_by_type = 'STAFF') = (created_by_staff_id IS NOT NULL))
);
-- One VERIFIED document per kind and provider (provider.yaml "Provider document"). Superseding
-- sets the old row SUPERSEDED before the new one becomes VERIFIED, in one transaction.
CREATE UNIQUE INDEX provider_documents_one_verified ON provider_documents (provider_id, kind)
    WHERE status = 'VERIFIED';
CREATE INDEX provider_documents_queue ON provider_documents (market_id, status, submitted_at);
CREATE INDEX provider_documents_provider ON provider_documents (provider_id, id);

-- A stage outcome names only a document of its own provider in its own market.
ALTER TABLE provider_stage_records
    ADD CONSTRAINT provider_stage_records_document_fkey FOREIGN KEY (document_id, provider_id, market_id)
        REFERENCES provider_documents (id, provider_id, market_id);

-- The files of a document, kept in P0.16's private file storage (stored_file_id).
CREATE TABLE provider_document_files (
    id                uuid         PRIMARY KEY,
    market_id         uuid         NOT NULL REFERENCES markets (id),
    document_id       uuid         NOT NULL,
    stored_file_id    uuid         NOT NULL UNIQUE,
    status            varchar(10)  NOT NULL CHECK (status IN ('PENDING', 'AVAILABLE', 'REJECTED')),
    content_type      varchar(40)  NOT NULL,
    size_bytes        bigint       NOT NULL CHECK (size_bytes > 0),
    upload_expires_at timestamptz  NOT NULL,
    uploaded_at       timestamptz,
    version           bigint       NOT NULL,
    created_at        timestamptz  NOT NULL,
    updated_at        timestamptz  NOT NULL,
    CONSTRAINT provider_document_files_document_fkey FOREIGN KEY (document_id, market_id)
        REFERENCES provider_documents (id, market_id),
    CONSTRAINT provider_document_files_uploaded CHECK ((status = 'AVAILABLE') = (uploaded_at IS NOT NULL))
);
CREATE INDEX provider_document_files_document ON provider_document_files (document_id, created_at);

-- The market's provider configuration, seeded per market (AGENTS.md, seed data) and read-only
-- through the API (getProviderRequirements). Every value is ILLUSTRATIVE until the owner confirms
-- it (provider.yaml Q4, Q6, Q7, Q8).
CREATE TABLE provider_settings (
    id                                    uuid        PRIMARY KEY,
    market_id                             uuid        NOT NULL UNIQUE REFERENCES markets (id),
    document_expiry_warning_days          integer     NOT NULL CHECK (document_expiry_warning_days >= 1),
    document_expiry_warning_days_illustrative boolean NOT NULL,
    version                               bigint      NOT NULL,
    created_at                            timestamptz NOT NULL,
    updated_at                            timestamptz NOT NULL
);

-- The checks each catalogue risk tier requires (Design §3.2, §13.1; Q4).
CREATE TABLE provider_requirement_sets (
    id                        uuid          PRIMARY KEY,
    market_id                 uuid          NOT NULL REFERENCES markets (id),
    risk_tier_code            varchar(60)   NOT NULL,
    required_stages           varchar(40)[] NOT NULL,
    vetting_approval_required boolean       NOT NULL,
    illustrative              boolean       NOT NULL,
    version                   bigint        NOT NULL,
    created_at                timestamptz   NOT NULL,
    updated_at                timestamptz   NOT NULL,
    CONSTRAINT provider_requirement_sets_market_tier_key UNIQUE (market_id, risk_tier_code),
    CONSTRAINT provider_requirement_sets_recordable_stages CHECK (required_stages <@ ARRAY[
        'SCREENING_CALL', 'INTERVIEW_AND_SKILLS_ASSESSMENT', 'IDENTITY_AND_DOCUMENT_VERIFICATION', 'REFERENCE_CHECKS',
        'POLICE_CLEARANCE', 'HEALTH_CHECK', 'TRAINING']::varchar(40)[])
);

-- The skills the market recognises, each qualifying for one catalogue category (Q8).
CREATE TABLE provider_skill_definitions (
    id            uuid        PRIMARY KEY,
    market_id     uuid        NOT NULL REFERENCES markets (id),
    code          varchar(60) NOT NULL CHECK (code ~ '^[a-z][a-z0-9]*(-[a-z0-9]+)*$'),
    category_code varchar(60) NOT NULL,
    sort_order    integer     NOT NULL,
    illustrative  boolean     NOT NULL,
    version       bigint      NOT NULL,
    created_at    timestamptz NOT NULL,
    updated_at    timestamptz NOT NULL,
    CONSTRAINT provider_skill_definitions_market_code_key UNIQUE (market_id, code),
    CONSTRAINT provider_skill_definitions_id_market_id_key UNIQUE (id, market_id)
);

CREATE TABLE provider_skill_definition_names (
    skill_definition_id uuid         NOT NULL REFERENCES provider_skill_definitions (id),
    language_code       varchar(35)  NOT NULL REFERENCES languages (code),
    name                varchar(200) NOT NULL,
    needs_review        boolean      NOT NULL,
    PRIMARY KEY (skill_definition_id, language_code)
);

-- A skill's certification levels, lowest first (Design §7.4; Q7).
CREATE TABLE provider_certification_levels (
    id                  uuid        PRIMARY KEY,
    market_id           uuid        NOT NULL REFERENCES markets (id),
    skill_definition_id uuid        NOT NULL,
    code                varchar(60) NOT NULL CHECK (code ~ '^[a-z][a-z0-9]*(-[a-z0-9]+)*$'),
    sort_order          integer     NOT NULL,
    version             bigint      NOT NULL,
    created_at          timestamptz NOT NULL,
    updated_at          timestamptz NOT NULL,
    CONSTRAINT provider_certification_levels_skill_code_key UNIQUE (skill_definition_id, code),
    CONSTRAINT provider_certification_levels_skill_fkey FOREIGN KEY (skill_definition_id, market_id)
        REFERENCES provider_skill_definitions (id, market_id)
);

CREATE TABLE provider_certification_level_names (
    certification_level_id uuid         NOT NULL REFERENCES provider_certification_levels (id),
    language_code          varchar(35)  NOT NULL REFERENCES languages (code),
    name                   varchar(200) NOT NULL,
    needs_review           boolean      NOT NULL,
    PRIMARY KEY (certification_level_id, language_code)
);
