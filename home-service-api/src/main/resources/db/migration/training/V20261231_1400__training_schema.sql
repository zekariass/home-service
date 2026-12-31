-- Training module schema, first part (Plan P1.T1a; contract contracts/openapi/modules/training.yaml,
-- P1.T0-C): the market's quiz settings, the module library (modules, their draft and their
-- published versions), lesson views, quiz attempts graded by the server, module completions and
-- the Idempotency-Key records of the operations that carry one. Practical sign-offs, certification
-- paths, certification awards and content files follow in later parts of P1.T1.
--
-- Training results are personal data about a worker (training.yaml, "Personal data"): attempts
-- hold the answers chosen and the device's claims. Nothing here is logged, and no free text is put
-- into the AuditLog or StatusHistory, which only reference these rows. Status changes of modules,
-- attempts and completions are recorded in the administration module's status history.
--
-- Provider IDs and catalogue codes are other modules' identifiers, kept as values without a
-- foreign key, as other modules do. A module's content (names, lessons, the quiz and its answer
-- keys) is one JSON document (training.yaml TrainingModuleContent), stored as text in the form the
-- training module writes: the draft on the module, and each published version on its own row,
-- which never changes.

CREATE TABLE training_settings (
    id                               uuid        PRIMARY KEY,
    market_id                        uuid        NOT NULL REFERENCES markets (id),
    -- Every value is ILLUSTRATIVE until the owner decides (training.yaml Q2, Q3, Q4).
    quiz_pass_mark_percent           integer     NOT NULL CHECK (quiz_pass_mark_percent BETWEEN 1 AND 100),
    -- Retakes allowed after the first submitted attempt of a module; null: no limit.
    quiz_retake_limit                integer     CHECK (quiz_retake_limit >= 0),
    quiz_retake_wait_hours           integer     NOT NULL CHECK (quiz_retake_wait_hours >= 0),
    quiz_attempt_expiry_hours        integer     NOT NULL CHECK (quiz_attempt_expiry_hours >= 1),
    offline_attempts_count           boolean     NOT NULL,
    online_submission_window_minutes integer     NOT NULL CHECK (online_submission_window_minutes >= 1),
    illustrative                     boolean     NOT NULL,
    version                          bigint      NOT NULL,
    created_at                       timestamptz NOT NULL,
    updated_at                       timestamptz NOT NULL,
    CONSTRAINT training_settings_market_key UNIQUE (market_id)
);

CREATE TABLE training_modules (
    id                     uuid         PRIMARY KEY,
    market_id              uuid         NOT NULL REFERENCES markets (id),
    -- Chosen by staff, never changes (training.yaml TrainingModuleCode).
    code                   varchar(60)  NOT NULL CHECK (code ~ '^[a-z][a-z0-9]*(-[a-z0-9]+)*$'),
    status                 varchar(10)  NOT NULL CHECK (status IN ('DRAFT', 'PUBLISHED', 'RETIRED')),
    -- The draft's content, JSON (TrainingModuleContent, with its answer keys). Staff only.
    draft_content          text         NOT NULL,
    -- Whether the draft differs from the current version (always true before the first publication).
    draft_changed          boolean      NOT NULL,
    -- The latest published version, and when it was published; null before the first publication.
    current_version        integer      CHECK (current_version >= 1),
    published_at           timestamptz,
    retired_at             timestamptz,
    retired_by_type        varchar(10)  CHECK (retired_by_type IN ('STAFF', 'SYSTEM')),
    retired_by_staff_id    uuid,
    -- Free text for staff (TrainingStaffNote): never logged, never in the AuditLog.
    retirement_reason      varchar(500) CHECK (length(retirement_reason) >= 1),
    created_by_staff_id    uuid         NOT NULL,
    version                bigint       NOT NULL,
    created_at             timestamptz  NOT NULL,
    updated_at             timestamptz  NOT NULL,
    CONSTRAINT training_modules_market_code_key UNIQUE (market_id, code),
    CONSTRAINT training_modules_id_market_id_key UNIQUE (id, market_id),
    CONSTRAINT training_modules_published_complete
        CHECK ((current_version IS NULL) = (published_at IS NULL)),
    CONSTRAINT training_modules_published_has_version
        CHECK (status = 'DRAFT' OR status = 'RETIRED' OR current_version IS NOT NULL),
    CONSTRAINT training_modules_draft_never_published
        CHECK (status <> 'DRAFT' OR current_version IS NULL),
    CONSTRAINT training_modules_retirement_complete
        CHECK ((status = 'RETIRED') = (retired_at IS NOT NULL)
               AND (retired_at IS NULL) = (retired_by_type IS NULL)
               AND (retired_at IS NULL) = (retirement_reason IS NULL)
               AND (retired_by_type = 'STAFF') = (retired_by_staff_id IS NOT NULL))
);

-- A published version, exactly as published: it never changes, so an attempt is always graded
-- against the questions it was issued for.
CREATE TABLE training_module_versions (
    id                    uuid         PRIMARY KEY,
    market_id             uuid         NOT NULL REFERENCES markets (id),
    module_id             uuid         NOT NULL,
    version_number        integer      NOT NULL CHECK (version_number >= 1),
    -- TrainingModuleContent as published, JSON, with its answer keys. Staff only.
    content               text         NOT NULL,
    -- The pass mark fixed into the version (the draft's, or the market's setting); null without a quiz.
    pass_mark_percent     integer      CHECK (pass_mark_percent BETWEEN 1 AND 100),
    published_at          timestamptz  NOT NULL,
    published_by_staff_id uuid         NOT NULL,
    -- Free text for staff: never logged, never in the AuditLog.
    note                  varchar(500) CHECK (length(note) >= 1),
    version               bigint       NOT NULL,
    created_at            timestamptz  NOT NULL,
    updated_at            timestamptz  NOT NULL,
    CONSTRAINT training_module_versions_number_key UNIQUE (module_id, version_number),
    CONSTRAINT training_module_versions_module_fkey FOREIGN KEY (module_id, market_id)
        REFERENCES training_modules (id, market_id)
);

-- The lessons a provider has viewed (progress only, training.yaml Q10): a set, one row per lesson.
CREATE TABLE training_lesson_views (
    id             uuid        PRIMARY KEY,
    market_id      uuid        NOT NULL REFERENCES markets (id),
    provider_id    uuid        NOT NULL,
    module_id      uuid        NOT NULL,
    lesson_id      varchar(40) NOT NULL,
    -- The version the lesson was first reported viewed in.
    module_version integer     NOT NULL CHECK (module_version >= 1),
    -- The device's claim, shown to staff, never used for a rule.
    viewed_at      timestamptz,
    -- When the server first received it, by its clock.
    received_at    timestamptz NOT NULL,
    version        bigint      NOT NULL,
    created_at     timestamptz NOT NULL,
    updated_at     timestamptz NOT NULL,
    CONSTRAINT training_lesson_views_lesson_key UNIQUE (provider_id, module_id, lesson_id),
    CONSTRAINT training_lesson_views_module_fkey FOREIGN KEY (module_id, market_id)
        REFERENCES training_modules (id, market_id)
);

CREATE TABLE training_quiz_attempts (
    id                       uuid        PRIMARY KEY,
    market_id                uuid        NOT NULL REFERENCES markets (id),
    provider_id              uuid        NOT NULL,
    module_id                uuid        NOT NULL,
    module_version           integer     NOT NULL CHECK (module_version >= 1),
    status                   varchar(10) NOT NULL CHECK (status IN ('ISSUED', 'SUBMITTED', 'EXPIRED', 'VOIDED')),
    issued_at                timestamptz NOT NULL,
    expires_at               timestamptz NOT NULL,
    -- Fixed when the attempt is issued, from its version.
    question_count           integer     NOT NULL CHECK (question_count >= 1),
    pass_mark_percent        integer     NOT NULL CHECK (pass_mark_percent BETWEEN 1 AND 100),
    -- The submission, once received: when by the server's clock, in which language, the server's
    -- grade, whether it counts (Q4), the chosen options (JSON, staff only), and an HMAC fingerprint
    -- of the language and answers with the ID of the server key it was computed with, which tells
    -- a resend from different answers. Never the raw answers outside this row.
    received_at              timestamptz,
    language                 varchar(3),
    outcome                  varchar(6)  CHECK (outcome IN ('PASSED', 'FAILED')),
    correct_count            integer     CHECK (correct_count >= 0),
    counts_toward_completion boolean,
    answers                  text,
    fingerprint              bytea,
    fingerprint_key_id       varchar(40),
    -- The device's claims, shown to staff, never used for a rule.
    claimed_started_at       timestamptz,
    claimed_completed_at     timestamptz,
    claimed_taken_offline    boolean,
    version                  bigint      NOT NULL,
    created_at               timestamptz NOT NULL,
    updated_at               timestamptz NOT NULL,
    CONSTRAINT training_quiz_attempts_id_market_id_key UNIQUE (id, market_id),
    CONSTRAINT training_quiz_attempts_module_fkey FOREIGN KEY (module_id, market_id)
        REFERENCES training_modules (id, market_id),
    CONSTRAINT training_quiz_attempts_version_fkey FOREIGN KEY (module_id, module_version)
        REFERENCES training_module_versions (module_id, version_number),
    CONSTRAINT training_quiz_attempts_expiry_after_issue CHECK (expires_at > issued_at),
    CONSTRAINT training_quiz_attempts_submission_complete
        CHECK ((received_at IS NULL) = (language IS NULL)
               AND (received_at IS NULL) = (outcome IS NULL)
               AND (received_at IS NULL) = (correct_count IS NULL)
               AND (received_at IS NULL) = (counts_toward_completion IS NULL)
               AND (received_at IS NULL) = (answers IS NULL)
               AND (received_at IS NULL) = (fingerprint IS NULL)
               AND (received_at IS NULL) = (fingerprint_key_id IS NULL)),
    CONSTRAINT training_quiz_attempts_submitted_has_submission
        CHECK (status <> 'SUBMITTED' OR received_at IS NOT NULL),
    CONSTRAINT training_quiz_attempts_open_has_no_submission
        CHECK (status NOT IN ('ISSUED', 'EXPIRED') OR received_at IS NULL),
    CONSTRAINT training_quiz_attempts_correct_within_count
        CHECK (correct_count IS NULL OR correct_count <= question_count)
);

-- At most one open (ISSUED) attempt per provider and module (training.yaml "QUIZZES").
CREATE UNIQUE INDEX training_quiz_attempts_one_open
    ON training_quiz_attempts (provider_id, module_id) WHERE status = 'ISSUED';

CREATE INDEX training_quiz_attempts_provider_module ON training_quiz_attempts (provider_id, module_id);

-- A provider's completion of a module, and what it rests on. The practical sign-off it may rest
-- on is added with the sign-offs (P1.T1b); until then a completion rests on a PASSED attempt only.
CREATE TABLE training_completions (
    id           uuid        PRIMARY KEY,
    market_id    uuid        NOT NULL REFERENCES markets (id),
    provider_id  uuid        NOT NULL,
    module_id    uuid        NOT NULL,
    status       varchar(10) NOT NULL CHECK (status IN ('COMPLETED', 'WITHDRAWN')),
    attempt_id   uuid,
    completed_at timestamptz NOT NULL,
    withdrawn_at timestamptz,
    version      bigint      NOT NULL,
    created_at   timestamptz NOT NULL,
    updated_at   timestamptz NOT NULL,
    CONSTRAINT training_completions_id_market_id_key UNIQUE (id, market_id),
    CONSTRAINT training_completions_module_fkey FOREIGN KEY (module_id, market_id)
        REFERENCES training_modules (id, market_id),
    CONSTRAINT training_completions_attempt_fkey FOREIGN KEY (attempt_id, market_id)
        REFERENCES training_quiz_attempts (id, market_id),
    CONSTRAINT training_completions_withdrawal_complete
        CHECK ((status = 'WITHDRAWN') = (withdrawn_at IS NOT NULL))
);

-- At most one COMPLETED completion per provider and module; a later one is a new row.
CREATE UNIQUE INDEX training_completions_one_completed
    ON training_completions (provider_id, module_id) WHERE status = 'COMPLETED';

-- Idempotency-Key records (fulfilment.yaml IdempotencyKey, training.yaml "Retries"): per caller,
-- operation and key, an HMAC fingerprint of the request (method, path and canonical body, never
-- the body itself) with the ID of the server key it was computed with, and the first request's
-- final answer, which a retry with the same key and fingerprint gets again until expires_at: the
-- record it created, or the refusal it got (its status, problem type, title, detail and
-- properties, which hold IDs and times only). Expired keys are deleted by an hourly timer per market.
CREATE TABLE training_idempotency_keys (
    id                 uuid        PRIMARY KEY,
    market_id          uuid        NOT NULL REFERENCES markets (id),
    operation          varchar(60) NOT NULL,
    -- The caller's actor, for example PROVIDER:<account ID>.
    caller             varchar(80) NOT NULL,
    idempotency_key    varchar(64) NOT NULL CHECK (idempotency_key ~ '^[A-Za-z0-9-]{16,64}$'),
    fingerprint        bytea       NOT NULL,
    fingerprint_key_id varchar(40) NOT NULL,
    result_id          uuid,
    refusal            jsonb,
    created_at         timestamptz NOT NULL,
    expires_at         timestamptz NOT NULL,
    CONSTRAINT training_idempotency_keys_key UNIQUE (market_id, operation, caller, idempotency_key),
    CONSTRAINT training_idempotency_keys_one_answer CHECK ((result_id IS NULL) <> (refusal IS NULL))
);

CREATE INDEX training_idempotency_keys_expiry ON training_idempotency_keys (market_id, expires_at);
