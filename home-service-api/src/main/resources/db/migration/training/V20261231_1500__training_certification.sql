-- Training module schema, certification part (Plan P1.T1b-1; contract
-- contracts/openapi/modules/training.yaml "COMPLETIONS, CERTIFICATION PATHS AND AWARDS"): the
-- certification path of each skill (which modules each of its levels requires) and the
-- certification awards made from providers' completions.
--
-- Certification levels themselves are the provider module's market configuration (skill
-- definitions and their levels); skill and level codes are kept here as values without a foreign
-- key, as provider IDs are. Awards are personal data about a worker: nothing here is logged, and
-- the free text (a path's note, an award's end reason) stays on the row, never in the AuditLog or
-- StatusHistory, which only reference it.
--
-- No path is seeded: a path names published modules, and no market has any yet. Until staff set
-- one, a skill's path is shown with pathVersion 0 and illustrative true, and training awards
-- nothing for it (training.yaml Q5, ILLUSTRATIVE placeholder).

-- One row per skill whose path has been set; replacing the path increments path_version. The
-- levels are one JSON document in the form the training module writes:
-- [{"levelCode": ..., "requiredModuleIds": [...], "validForMonths": n or null}], in the order given.
CREATE TABLE training_certification_paths (
    id                    uuid        PRIMARY KEY,
    market_id             uuid        NOT NULL REFERENCES markets (id),
    skill_code            varchar(60) NOT NULL,
    path_version          integer     NOT NULL CHECK (path_version >= 1),
    levels                text        NOT NULL,
    illustrative          boolean     NOT NULL,
    note                  varchar(500),
    updated_by_staff_id   uuid        NOT NULL,
    version               bigint      NOT NULL,
    created_at            timestamptz NOT NULL,
    updated_at            timestamptz NOT NULL,
    CONSTRAINT training_certification_paths_skill_key UNIQUE (market_id, skill_code)
);

-- A certification level a provider earned for a skill through training, and the completions it
-- rests on (their IDs, a JSON array). ACTIVE awards set the provider's level for the skill
-- (through the provider module); a REVOKED or EXPIRED award has ended.
CREATE TABLE training_certification_awards (
    id                         uuid        PRIMARY KEY,
    market_id                  uuid        NOT NULL REFERENCES markets (id),
    provider_id                uuid        NOT NULL,
    skill_code                 varchar(60) NOT NULL,
    level_code                 varchar(60) NOT NULL,
    status                     varchar(10) NOT NULL CHECK (status IN ('ACTIVE', 'REVOKED', 'EXPIRED')),
    awarded_at                 timestamptz NOT NULL,
    path_version               integer     NOT NULL CHECK (path_version >= 1),
    completion_ids             text        NOT NULL,
    applied_to_provider_record boolean     NOT NULL,
    -- The last day the award is valid, in the market's time zone; null: no expiry (Q6).
    expires_on                 date,
    ended_at                   timestamptz,
    -- Null for an expiry (the system) and for an active award; the staff user who revoked it.
    ended_by_staff_id          uuid,
    end_reason                 varchar(500),
    version                    bigint      NOT NULL,
    created_at                 timestamptz NOT NULL,
    updated_at                 timestamptz NOT NULL,
    CONSTRAINT training_certification_awards_ended_complete
        CHECK ((status = 'ACTIVE') = (ended_at IS NULL)),
    CONSTRAINT training_certification_awards_revocation_complete
        CHECK ((status = 'REVOKED') = (ended_by_staff_id IS NOT NULL AND end_reason IS NOT NULL)),
    CONSTRAINT training_certification_awards_expiry_has_date
        CHECK (status <> 'EXPIRED' OR expires_on IS NOT NULL)
);

-- At most one ACTIVE award per provider, skill and level.
CREATE UNIQUE INDEX training_certification_awards_one_active
    ON training_certification_awards (provider_id, skill_code, level_code) WHERE status = 'ACTIVE';

CREATE INDEX training_certification_awards_provider ON training_certification_awards (provider_id, skill_code);

CREATE INDEX training_certification_awards_newest ON training_certification_awards (market_id, awarded_at DESC, id DESC);
