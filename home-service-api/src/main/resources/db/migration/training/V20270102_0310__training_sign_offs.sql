-- Practical sign-offs, voided quiz attempts and completions that rest on a sign-off (P1.T1b-2,
-- training.yaml "PRACTICAL SIGN-OFF" and "COMPLETIONS, CERTIFICATION PATHS AND AWARDS").

-- A practical assessment of a provider for a module, recorded by its trainer (the signed-in staff
-- user). Each one is a new row; a row recorded in error is VOIDED with a reason, never changed
-- otherwise. Notes and reasons are free text for staff: never logged, never in the AuditLog.
CREATE TABLE training_practical_sign_offs (
    id                 uuid         PRIMARY KEY,
    market_id          uuid         NOT NULL REFERENCES markets (id),
    provider_id        uuid         NOT NULL,
    module_id          uuid         NOT NULL,
    -- The module's current version when the sign-off was recorded.
    module_version     integer      NOT NULL CHECK (module_version >= 1),
    outcome            varchar(17)  NOT NULL CHECK (outcome IN ('COMPETENT', 'NOT_YET_COMPETENT')),
    -- The day of the assessment, in the market's time zone.
    assessed_on        date         NOT NULL,
    note               varchar(500) CHECK (length(note) >= 1),
    trainer_staff_id   uuid         NOT NULL,
    recorded_at        timestamptz  NOT NULL,
    status             varchar(8)   NOT NULL CHECK (status IN ('RECORDED', 'VOIDED')),
    voided_at          timestamptz,
    voided_by_staff_id uuid,
    void_reason        varchar(500) CHECK (length(void_reason) >= 1),
    version            bigint       NOT NULL,
    created_at         timestamptz  NOT NULL,
    updated_at         timestamptz  NOT NULL,
    CONSTRAINT training_practical_sign_offs_id_market_id_key UNIQUE (id, market_id),
    CONSTRAINT training_practical_sign_offs_module_fkey FOREIGN KEY (module_id, market_id)
        REFERENCES training_modules (id, market_id),
    CONSTRAINT training_practical_sign_offs_version_fkey FOREIGN KEY (module_id, module_version)
        REFERENCES training_module_versions (module_id, version_number),
    CONSTRAINT training_practical_sign_offs_void_complete
        CHECK ((status = 'VOIDED') = (voided_at IS NOT NULL)
               AND (voided_at IS NULL) = (voided_by_staff_id IS NULL)
               AND (voided_at IS NULL) = (void_reason IS NULL))
);

CREATE INDEX training_practical_sign_offs_provider_module ON training_practical_sign_offs (provider_id, module_id);

-- Who voided an attempt, when and why (a reason for staff, never in the AuditLog).
ALTER TABLE training_quiz_attempts
    ADD COLUMN voided_at          timestamptz,
    ADD COLUMN voided_by_staff_id uuid,
    ADD COLUMN void_reason        varchar(500) CHECK (length(void_reason) >= 1),
    ADD CONSTRAINT training_quiz_attempts_void_complete
        CHECK ((status = 'VOIDED' OR voided_at IS NULL)
               AND (voided_at IS NULL) = (voided_by_staff_id IS NULL)
               AND (voided_at IS NULL) = (void_reason IS NULL));

-- The COMPETENT sign-off a completion rests on, for a module that needs one. A completion rests
-- on an attempt, a sign-off or both.
ALTER TABLE training_completions
    ADD COLUMN sign_off_id uuid,
    ADD CONSTRAINT training_completions_sign_off_fkey FOREIGN KEY (sign_off_id, market_id)
        REFERENCES training_practical_sign_offs (id, market_id),
    ADD CONSTRAINT training_completions_rests_on_something
        CHECK (attempt_id IS NOT NULL OR sign_off_id IS NOT NULL);
