-- Training decisions Q1, Q12 and Q14 (Plan P1.T1-decisions-2; training.yaml), DECIDED by the owner
-- on 2026-12-31 (docs/DECISION_REGISTER.md, "Training").

-- Q14: the days a provider holding a level has, after a path change adds modules to it, to
-- complete them before the award lapses. Per market; seeded by each market's own migration. Null:
-- not configured, and a path change that needs a grace period is refused.
ALTER TABLE training_settings
    ADD COLUMN certification_grace_days integer CHECK (certification_grace_days >= 0);

-- Q12: the languages every module must be offered in, each with a native speaker's review
-- recorded, to count for certification (a JSON array of language codes, each one of the market's
-- languages; the training module checks that when it reads it). Per market; seeded by each
-- market's own migration. Null: not configured, and no module counts. Not the market's app
-- languages, so a language the market adds for its apps does not stop modules counting.
ALTER TABLE training_settings
    ADD COLUMN certification_languages text;

-- Q14: an award also expires when a path change's grace period ends with an added module not
-- completed, whether or not the award has a validity of its own (expires_on stays what it was; the
-- end is ended_at, which training_certification_awards_ended_complete requires).
ALTER TABLE training_certification_awards DROP CONSTRAINT training_certification_awards_expiry_has_date;

-- Q12: the languages of a published version a native speaker reviewed (a JSON array of language
-- codes), recorded when it is published. A module counts for certification only when its current
-- version has every certification language of the market here.
-- OPEN-QUESTION (Q12, https://github.com/zekariass/home-service/pull/94): versions published before
-- this have none, so those modules stop counting for new awards until they are republished with
-- reviews (existing awards stay). Placeholder: fail closed, as the decision requires a recorded
-- review.
ALTER TABLE training_module_versions
    ADD COLUMN reviewed_languages text NOT NULL DEFAULT '[]';

-- Q1: a change of a skill's certification path, proposed by one staff member and applied only when
-- another approves it (maker-checker). levels is the proposed path, JSON as in
-- training_certification_paths. A skill has at most one PENDING_APPROVAL change.
CREATE TABLE training_certification_path_changes (
    id                     uuid         PRIMARY KEY,
    market_id              uuid         NOT NULL REFERENCES markets (id),
    skill_code             varchar(60)  NOT NULL,
    based_on_path_version  integer      NOT NULL CHECK (based_on_path_version >= 0),
    levels                 text         NOT NULL,
    -- Free text for staff (TrainingStaffNote): never logged, never in the AuditLog.
    note                   varchar(500) CHECK (length(note) >= 1),
    status                 varchar(20)  NOT NULL CHECK (status IN ('PENDING_APPROVAL', 'APPROVED', 'REJECTED')),
    proposed_by_staff_id   uuid         NOT NULL,
    proposed_at            timestamptz  NOT NULL,
    decided_by_staff_id    uuid,
    decided_at             timestamptz,
    -- Free text for staff (TrainingStaffNote): never logged, never in the AuditLog.
    rejection_reason       varchar(500) CHECK (length(rejection_reason) >= 1),
    applied_path_version   integer      CHECK (applied_path_version >= 1),
    version                bigint       NOT NULL,
    created_at             timestamptz  NOT NULL,
    updated_at             timestamptz  NOT NULL,
    CONSTRAINT training_certification_path_changes_decision_complete
        CHECK ((status = 'PENDING_APPROVAL') = (decided_at IS NULL)
               AND (decided_at IS NULL) = (decided_by_staff_id IS NULL)
               AND (status = 'REJECTED') = (rejection_reason IS NOT NULL)
               AND (status = 'APPROVED') = (applied_path_version IS NOT NULL)),
    -- The proposer never approves their own change.
    CONSTRAINT training_certification_path_changes_checker_is_not_maker
        CHECK (status <> 'APPROVED' OR decided_by_staff_id <> proposed_by_staff_id)
);

CREATE UNIQUE INDEX training_certification_path_changes_one_pending
    ON training_certification_path_changes (market_id, skill_code) WHERE status = 'PENDING_APPROVAL';

CREATE INDEX training_certification_path_changes_status
    ON training_certification_path_changes (market_id, status, proposed_at);
